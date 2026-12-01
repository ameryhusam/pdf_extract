package com.example.workspace

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

private const val TAG = "PdfBookImageRenderer"

enum class PageImageIntegrityStatus {
    VALID,
    MISSING,
    CORRUPTED
}

/**
 * Filesystem slot for a single workspace page image (1.png..N.png).
 * Never persisted as a Room row.
 */
data class WorkspaceImageSlot(
    val imageNumber: Int,
    val sourcePdfPageNumber: Int,
    val file: File,
    val status: PageImageIntegrityStatus
)

/**
 * Result of scanning a workspace images/ folder:
 * - cover.png is checked independently and excluded from 1..N numbering.
 * - Missing cover.png never alters image numbers.
 * - Missing intermediate N.png is reported in missingImageNumbers as a sequence gap without renumbering later images.
 */
data class WorkspaceImagesScanResult(
    val imagesDir: File,
    val coverFile: File,
    val coverStatus: PageImageIntegrityStatus,
    val expectedImageCount: Int,
    val slots: List<WorkspaceImageSlot>,
    val missingImageNumbers: List<Int>,
    val corruptedImageNumbers: List<Int>
) {
    val hasSequenceGaps: Boolean get() = missingImageNumbers.isNotEmpty()
}

data class RenderedWorkspaceImagesResult(
    val sourceSha256: String,
    val totalPdfPages: Int,
    val totalImagePages: Int,
    val imagesDir: File,
    val coverFile: File
)

class SourceSha256MismatchException(
    val expectedSha256: String,
    val actualSha256: String
) : IOException("بصمة الملف المصدر SHA-256 لا تطابق القيمة المتوقعة.")

class PdfBookImageRenderer(
    private val sha256Calculator: suspend (Context, Uri) -> String = { ctx, uri ->
        computeUriSha256(ctx, uri)
    },
    private val pdfConverter: (suspend (
        context: Context,
        uri: Uri,
        workspacePath: String,
        outputDir: File,
        targetWidth: Int,
        onProgress: (currentPdfPage: Int, totalPdfPages: Int) -> Unit
    ) -> Int)? = null
) {

    suspend fun verifyAndConvertPdfToImages(
        context: Context,
        uri: Uri,
        workspacePath: String,
        expectedSourceSha256: String? = null,
        targetWidth: Int = 1440,
        onProgress: (currentPdfPage: Int, totalPdfPages: Int) -> Unit = { _, _ -> }
    ): RenderedWorkspaceImagesResult = withContext(Dispatchers.IO) {
        val actualSha256 = sha256Calculator(context, uri)
        val normalizedExpected = expectedSourceSha256?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (normalizedExpected != null && normalizedExpected != actualSha256.lowercase(Locale.ROOT)) {
            throw SourceSha256MismatchException(
                expectedSha256 = normalizedExpected,
                actualSha256 = actualSha256
            )
        }

        val finalImagesDir = workspaceImagesDirectory(context, workspacePath)
        val stagingDir = File(finalImagesDir.parentFile, "images_staging_${System.currentTimeMillis()}")
        stagingDir.mkdirs()

        try {
            val totalPdfPages = if (pdfConverter != null) {
                pdfConverter.invoke(context, uri, workspacePath, stagingDir, targetWidth, onProgress)
            } else {
                renderPdfDocumentToDir(
                    context = context,
                    uri = uri,
                    outputDir = stagingDir,
                    targetWidth = targetWidth,
                    onProgress = onProgress
                )
            }

            if (totalPdfPages <= 0) {
                throw IOException("لم يتم تحويل أي صفحة من ملف الـ PDF.")
            }

            // Atomically swap staging directory into final images directory
            if (finalImagesDir.exists()) {
                finalImagesDir.deleteRecursively()
            }
            if (!stagingDir.renameTo(finalImagesDir)) {
                stagingDir.copyRecursively(finalImagesDir, overwrite = true)
                stagingDir.deleteRecursively()
            }

            val totalImagePages = (totalPdfPages - 1).coerceAtLeast(0)
            val verificationScan = scanWorkspaceImages(finalImagesDir, totalImagePages)
            if (verificationScan.coverStatus != PageImageIntegrityStatus.VALID ||
                verificationScan.hasSequenceGaps ||
                verificationScan.corruptedImageNumbers.isNotEmpty()
            ) {
                finalImagesDir.deleteRecursively()
                throw IOException(
                    "فشل التحقق من اكتمال وسلامة الصور المحولة (حالة الغلاف: ${verificationScan.coverStatus}، فجوات: ${verificationScan.missingImageNumbers}، تالف: ${verificationScan.corruptedImageNumbers})."
                )
            }

            RenderedWorkspaceImagesResult(
                sourceSha256 = actualSha256,
                totalPdfPages = totalPdfPages,
                totalImagePages = totalImagePages,
                imagesDir = finalImagesDir,
                coverFile = coverFile(finalImagesDir)
            )
        } catch (e: Exception) {
            stagingDir.deleteRecursively()
            throw e
        }
    }

    private suspend fun renderPdfDocumentToDir(
        context: Context,
        uri: Uri,
        outputDir: File,
        targetWidth: Int,
        onProgress: (currentPdfPage: Int, totalPdfPages: Int) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        // Primary: native Android PdfRenderer; Fallback: PDFBox PDFRenderer if native PdfRenderer cannot open stream/page
        try {
            renderWithNativePdfRenderer(context, uri, outputDir, targetWidth, onProgress)
        } catch (nativeError: Exception) {
            Log.w(TAG, "Native PdfRenderer failed, trying PDFBox renderer: ${nativeError.message}")
            renderWithPdfBox(context, uri, outputDir, targetWidth, onProgress)
        }
    }

    private suspend fun renderWithNativePdfRenderer(
        context: Context,
        uri: Uri,
        outputDir: File,
        targetWidth: Int,
        onProgress: (currentPdfPage: Int, totalPdfPages: Int) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("تعذر فتح ملف الـ PDF لتصيير الصفحات.")

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val total = renderer.pageCount
                if (total <= 0) throw IOException("ملف الـ PDF لا يحتوي على صفحات.")
                for (index in 0 until total) {
                    coroutineContext.ensureActive()
                    val pdfPageNumber = index + 1
                    val outFile = if (pdfPageNumber == 1) {
                        coverFile(outputDir)
                    } else {
                        imageFile(outputDir, pdfPageNumber - 1)
                    }
                    renderer.openPage(index).use { page ->
                        val width = targetWidth.coerceAtLeast(720)
                        val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val height = (width * aspect).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            saveBitmapAsPng(bitmap, outFile)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    onProgress(pdfPageNumber, total)
                }
                total
            }
        }
    }

    private suspend fun renderWithPdfBox(
        context: Context,
        uri: Uri,
        outputDir: File,
        targetWidth: Int,
        onProgress: (currentPdfPage: Int, totalPdfPages: Int) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("تعذر فتح مجرى ملف الـ PDF.")

        inputStream.use { stream ->
            PDDocument.load(stream).use { pdDoc ->
                val total = pdDoc.numberOfPages
                if (total <= 0) throw IOException("ملف الـ PDF لا يحتوي على صفحات.")
                val pdfBoxRenderer = PDFRenderer(pdDoc)
                for (index in 0 until total) {
                    coroutineContext.ensureActive()
                    val pdfPageNumber = index + 1
                    val page = pdDoc.getPage(index)
                    val ptWidth = page.mediaBox?.width?.coerceAtLeast(72f) ?: 595f
                    val scale = (targetWidth.coerceAtLeast(720).toFloat() / ptWidth).coerceIn(0.8f, 3.0f)
                    val bitmap = pdfBoxRenderer.renderImage(index, scale, ImageType.RGB)
                    try {
                        val outFile = if (pdfPageNumber == 1) {
                            coverFile(outputDir)
                        } else {
                            imageFile(outputDir, pdfPageNumber - 1)
                        }
                        saveBitmapAsPng(bitmap, outFile)
                    } finally {
                        bitmap.recycle()
                    }
                    onProgress(pdfPageNumber, total)
                }
                total
            }
        }
    }

    companion object {
        const val COVER_FILE_NAME = "cover.png"

        /**
         * Workspace image file name for 1-based image sequence (1.png = PDF page 2).
         */
        fun imageFileName(imageNumber: Int): String {
            require(imageNumber >= 1) { "رقم الصورة يجب أن يبدأ من 1 (cover.png للغلاف)." }
            return "$imageNumber.png"
        }

        fun coverFile(imagesDir: File): File = File(imagesDir, COVER_FILE_NAME)

        fun imageFile(imagesDir: File, imageNumber: Int): File = File(imagesDir, imageFileName(imageNumber))

        /**
         * Maps 1-based PDF page number to workspace image number:
         * - PDF page 1 -> null (cover.png, outside page sequence)
         * - PDF page N (>= 2) -> N - 1
         */
        fun pdfPageToImageNumber(pdfPageNumber: Int): Int? =
            if (pdfPageNumber >= 2) pdfPageNumber - 1 else null

        /**
         * Maps 1-based workspace image number to 1-based PDF page number (N.png -> PDF page N + 1).
         */
        fun imageNumberToPdfPage(imageNumber: Int): Int {
            require(imageNumber >= 1) { "رقم الصورة يجب أن يكون 1 على الأقل." }
            return imageNumber + 1
        }

        fun workspaceBaseDirectory(context: Context, workspacePath: String): File {
            val safeSegments = workspacePath.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
            return safeSegments.fold(File(context.filesDir, "workspaces")) { acc, seg -> File(acc, seg) }
        }

        fun workspaceImagesDirectory(context: Context, workspacePath: String): File {
            return File(workspaceBaseDirectory(context, workspacePath), "images")
        }

        fun deleteWorkspaceFiles(context: Context, workspacePath: String) {
            val dir = workspaceBaseDirectory(context, workspacePath)
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }

        fun verifyImageFileIntegrity(file: File): PageImageIntegrityStatus {
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                return PageImageIntegrityStatus.MISSING
            }
            if (file.length() < 8L) {
                return PageImageIntegrityStatus.CORRUPTED
            }
            val header = ByteArray(8)
            val readCount = runCatching {
                file.inputStream().use { it.read(header) }
            }.getOrDefault(-1)
            val pngSignature = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
            )
            if (readCount != 8 || !header.contentEquals(pngSignature)) {
                return PageImageIntegrityStatus.CORRUPTED
            }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) {
                return PageImageIntegrityStatus.CORRUPTED
            }
            return PageImageIntegrityStatus.VALID
        }

        /**
         * Scans the images/ directory directly on disk:
         * - cover.png is checked independently and excluded from 1..expectedImageCount.
         * - Missing cover.png leaves 1..expectedImageCount completely intact.
         * - Missing intermediate N.png is reported as a sequence gap without shifting or renumbering later images.
         */
        fun scanWorkspaceImages(
            context: Context,
            workspacePath: String,
            expectedImageCount: Int
        ): WorkspaceImagesScanResult {
            return scanWorkspaceImages(
                imagesDir = workspaceImagesDirectory(context, workspacePath),
                expectedImageCount = expectedImageCount
            )
        }

        fun scanWorkspaceImages(
            imagesDir: File,
            expectedImageCount: Int
        ): WorkspaceImagesScanResult {
            val cover = coverFile(imagesDir)
            val coverStatus = verifyImageFileIntegrity(cover)

            val slots = mutableListOf<WorkspaceImageSlot>()
            val missing = mutableListOf<Int>()
            val corrupted = mutableListOf<Int>()

            for (imageNum in 1..expectedImageCount.coerceAtLeast(0)) {
                val file = imageFile(imagesDir, imageNum)
                val status = verifyImageFileIntegrity(file)
                when (status) {
                    PageImageIntegrityStatus.MISSING -> missing.add(imageNum)
                    PageImageIntegrityStatus.CORRUPTED -> corrupted.add(imageNum)
                    PageImageIntegrityStatus.VALID -> Unit
                }
                slots.add(
                    WorkspaceImageSlot(
                        imageNumber = imageNum,
                        sourcePdfPageNumber = imageNumberToPdfPage(imageNum),
                        file = file,
                        status = status
                    )
                )
            }

            return WorkspaceImagesScanResult(
                imagesDir = imagesDir,
                coverFile = cover,
                coverStatus = coverStatus,
                expectedImageCount = expectedImageCount.coerceAtLeast(0),
                slots = slots,
                missingImageNumbers = missing,
                corruptedImageNumbers = corrupted
            )
        }

        fun saveBitmapAsPng(bitmap: Bitmap, outFile: File) {
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                    throw IOException("تعذر حفظ صورة الصفحة: ${outFile.name}")
                }
            }
        }

        suspend fun computeUriSha256(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
            val digest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = stream.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            } ?: throw IOException("تعذر فتح الملف لحساب بصمة SHA-256.")
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
