package com.example.pdf

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale

private const val TAG = "LocalPdfRepository"
private const val PREFS_NAME = "local_pdf_library"
private const val KEY_RECENT_PDFS = "recent_pdfs"
private const val MAX_RECENT_PDFS = 5

class PdfTooLargeException(message: String) : IOException(message)

class LocalPdfRepository {

    companion object {
        // Limit direct single-action processing to reduce peak memory use on mobile devices.
        const val MAX_LOCAL_PAGE_RANGE_BYTES = 14L * 1024L * 1024L
        const val MAX_PAGES_PER_IMAGE_BATCH = 10

        fun formatFileSize(bytes: Long): String {
            if (bytes <= 0L) return "غير معروف"
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            return when {
                mb >= 1.0 -> String.format(Locale.US, "%.2f MB", mb)
                kb >= 1.0 -> String.format(Locale.US, "%.1f KB", kb)
                else -> "$bytes B"
            }
        }

        fun validatePageRange(startInput: String, endInput: String, totalPages: Int): PageRangeValidationResult {
            if (totalPages <= 0) {
                return PageRangeValidationResult.Invalid("لا يحتوي الملف على صفحات صالحة.")
            }
            val start = startInput.trim().toIntOrNull()
                ?: return PageRangeValidationResult.Invalid("أدخل رقم صفحة بداية صحيحاً.")
            val end = endInput.trim().toIntOrNull()
                ?: return PageRangeValidationResult.Invalid("أدخل رقم صفحة نهاية صحيحاً.")

            if (start < 1 || end > totalPages || start > end) {
                return PageRangeValidationResult.Invalid("نطاق الصفحات يجب أن يكون بين 1 و $totalPages.")
            }
            if ((end - start + 1) > MAX_PAGES_PER_IMAGE_BATCH) {
                return PageRangeValidationResult.Invalid(
                    "الحد الأقصى للدفعة الواحدة هو $MAX_PAGES_PER_IMAGE_BATCH صفحات لضمان جودة وسرعة التحليل."
                )
            }
            return PageRangeValidationResult.Valid(start, end)
        }
    }

    suspend fun inspectPdfDocument(context: Context, uri: Uri): PdfLoadResult = withContext(Dispatchers.IO) {
        try {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                Log.d(TAG, "Persistable URI permission not granted by provider: ${e.message}")
            } catch (e: IllegalArgumentException) {
                Log.d(TAG, "Persistable URI permission unsupported: ${e.message}")
            }

            if (isVirtualDocument(context, uri)) {
                val streamTypes = context.contentResolver.getStreamTypes(uri, "application/pdf")
                if (streamTypes.isNullOrEmpty()) {
                    return@withContext PdfLoadResult.Error(
                        "هذا الملف افتراضي ولا يمكن قراءته مباشرة كملف PDF.",
                        PdfErrorReason.EMPTY_OR_UNREADABLE
                    )
                }
            }

            val documentFile = DocumentFile.fromSingleUri(context, uri)
            val resolvedName = resolveDisplayName(context, uri, documentFile)
            val resolvedSize = resolveFileSize(context, uri, documentFile)
            val resolvedMime = documentFile?.type ?: context.contentResolver.getType(uri)

            val hasPdfMime = resolvedMime.equals("application/pdf", ignoreCase = true)
            val hasPdfExtension = resolvedName.endsWith(".pdf", ignoreCase = true)
            if (!hasPdfMime && !hasPdfExtension && !hasPdfHeader(context, uri)) {
                return@withContext PdfLoadResult.Error(
                    "الملف المختار ليس بصيغة PDF صالحة.",
                    PdfErrorReason.INVALID_MIME_TYPE
                )
            }

            if (resolvedSize == 0L) {
                return@withContext PdfLoadResult.Error(
                    "الملف المختار فارغ (0 بايت).",
                    PdfErrorReason.EMPTY_OR_UNREADABLE
                )
            }

            val pageCount = readPdfPageCount(context, uri)
            if (pageCount <= 0) {
                return@withContext PdfLoadResult.Error(
                    "ملف الـ PDF لا يحتوي على صفحات مقروءة.",
                    PdfErrorReason.CORRUPTED_PDF
                )
            }

            val doc = LocalPdfDocument(
                uriString = uri.toString(),
                displayName = resolvedName,
                sizeBytes = resolvedSize.coerceAtLeast(0L),
                pageCount = pageCount,
                mimeType = resolvedMime ?: "application/pdf"
            )
            saveRecentPdf(context, doc)
            PdfLoadResult.Success(doc)
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission or password error inspecting PDF", e)
            PdfLoadResult.Error(
                "تعذر فتح الملف: قد يكون محمياً بكلمة مرور أو تم رفض صلاحية الوصول.",
                PdfErrorReason.PASSWORD_PROTECTED
            )
        } catch (e: IOException) {
            Log.e(TAG, "I/O error inspecting PDF", e)
            PdfLoadResult.Error(
                "تعذر قراءة ملف الـ PDF. تأكد من سلامة الملف.",
                PdfErrorReason.CORRUPTED_PDF
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error inspecting PDF", e)
            PdfLoadResult.Error(
                e.localizedMessage ?: "حدث خطأ غير متوقع أثناء فتح ملف الـ PDF.",
                PdfErrorReason.UNKNOWN
            )
        }
    }

    suspend fun renderPdfPage(
        context: Context,
        uri: Uri,
        pageIndex: Int,
        targetWidth: Int = 1080
    ): Bitmap? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withContext null
                    renderer.openPage(pageIndex).use { page ->
                        val width = targetWidth.coerceAtLeast(320)
                        val aspectRatio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val height = (width * aspectRatio).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to render PDF page $pageIndex", e)
            null
        }
    }

    suspend fun readPdfBytesForInline(
        context: Context,
        uri: Uri,
        maxBytes: Long = MAX_LOCAL_PAGE_RANGE_BYTES,
        expectedSizeBytes: Long = -1L,
        onProgress: ((Float) -> Unit)? = null
    ): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val output = ByteArrayOutputStream()
            var totalRead = 0L
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                totalRead += read
                if (totalRead > maxBytes) {
                    throw PdfTooLargeException(
                        "حجم ملف الـ PDF يتجاوز الحد المسموح للرفع المباشر (${formatFileSize(maxBytes)}). يرجى اختيار نطاق صفحات محدد للتحليل."
                    )
                }
                output.write(buffer, 0, read)
                if (expectedSizeBytes > 0L) {
                    onProgress?.invoke((totalRead.toFloat() / expectedSizeBytes.toFloat()).coerceIn(0f, 1f))
                }
            }
            val bytes = output.toByteArray()
            if (bytes.isEmpty()) {
                throw IOException("ملف الـ PDF فارغ.")
            }
            onProgress?.invoke(1f)
            bytes
        } ?: throw IOException("تعذر فتح مجرى القراءة لملف الـ PDF.")
    }

    suspend fun renderPageRangeToBitmaps(
        context: Context,
        uri: Uri,
        startPageOneBased: Int,
        endPageOneBased: Int,
        targetWidth: Int = 1200,
        onPageRendered: ((current: Int, total: Int) -> Unit)? = null
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val bitmaps = mutableListOf<Bitmap>()
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val safeStart = (startPageOneBased - 1).coerceIn(0, renderer.pageCount - 1)
                val safeEnd = (endPageOneBased - 1).coerceIn(safeStart, renderer.pageCount - 1)
                val totalToRender = (safeEnd - safeStart + 1).coerceAtLeast(1)
                for ((offset, index) in (safeStart..safeEnd).withIndex()) {
                    coroutineContext.ensureActive()
                    renderer.openPage(index).use { page ->
                        val width = targetWidth.coerceAtLeast(600)
                        val aspectRatio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val height = (width * aspectRatio).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmaps.add(bitmap)
                    }
                    onPageRendered?.invoke(offset + 1, totalToRender)
                }
            }
        } ?: throw IOException("تعذر فتح ملف الـ PDF لتصيير الصفحات.")
        bitmaps
    }

    data class RenderedPdfPage(
        val pageNumber: Int,
        val jpegBytes: ByteArray
    )

    data class RenderedPageBatch(
        val renderedPages: List<RenderedPdfPage>,
        val deferredPageNumbers: List<Int>
    )

    suspend fun renderPagesWithByteBudget(
        context: Context,
        uri: Uri,
        pageNumbers: List<Int>,
        targetWidth: Int = 1440,
        jpegQuality: Int = 85,
        maxBatchBytes: Long = 7L * 1024L * 1024L,
        onPageRendered: ((currentInBatch: Int, totalInBatch: Int, pageNumber: Int) -> Unit)? = null
    ): RenderedPageBatch = withContext(Dispatchers.IO) {
        if (pageNumbers.isEmpty()) {
            return@withContext RenderedPageBatch(emptyList(), emptyList())
        }
        val rendered = mutableListOf<RenderedPdfPage>()
        var accumulatedBytes = 0L
        var deferredIndex = pageNumbers.size

        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                for ((idx, pageNumber) in pageNumbers.withIndex()) {
                    coroutineContext.ensureActive()
                    val zeroBased = pageNumber - 1
                    if (zeroBased < 0 || zeroBased >= renderer.pageCount) {
                        continue
                    }

                    val jpegBytes = renderer.openPage(zeroBased).use { page ->
                        val width = targetWidth.coerceAtLeast(720)
                        val aspectRatio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val height = (width * aspectRatio).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val baos = ByteArrayOutputStream()
                            bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(60, 95), baos)
                            baos.toByteArray()
                        } finally {
                            bitmap.recycle()
                        }
                    }

                    if (rendered.isNotEmpty() && (accumulatedBytes + jpegBytes.size) > maxBatchBytes) {
                        deferredIndex = idx
                        break
                    }

                    rendered.add(RenderedPdfPage(pageNumber = pageNumber, jpegBytes = jpegBytes))
                    accumulatedBytes += jpegBytes.size
                    onPageRendered?.invoke(rendered.size, pageNumbers.size, pageNumber)
                }
            }
        } ?: throw IOException("تعذر فتح ملف الـ PDF لتصيير الصفحات.")

        val deferred = if (deferredIndex < pageNumbers.size) {
            pageNumbers.subList(deferredIndex, pageNumbers.size)
        } else {
            emptyList()
        }
        RenderedPageBatch(renderedPages = rendered, deferredPageNumbers = deferred)
    }

    fun getRecentPdfs(context: Context): List<LocalPdfDocument> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RECENT_PDFS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val uriString = obj.optString("uriString")
                    val name = obj.optString("displayName")
                    if (uriString.isNotBlank() && name.isNotBlank()) {
                        add(
                            LocalPdfDocument(
                                uriString = uriString,
                                displayName = name,
                                sizeBytes = obj.optLong("sizeBytes", 0L),
                                pageCount = obj.optInt("pageCount", 0),
                                mimeType = obj.optString("mimeType", "application/pdf"),
                                lastOpenedAt = obj.optLong("lastOpenedAt", 0L)
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse recent PDFs", e)
            emptyList()
        }
    }

    fun saveRecentPdf(context: Context, doc: LocalPdfDocument) {
        val current = getRecentPdfs(context).filterNot { it.uriString == doc.uriString }
        val updated = (listOf(doc) + current).take(MAX_RECENT_PDFS)
        writeRecentPdfs(context, updated)
    }

    fun removeRecentPdf(context: Context, uriString: String): List<LocalPdfDocument> {
        val updated = getRecentPdfs(context).filterNot { it.uriString == uriString }
        writeRecentPdfs(context, updated)
        return updated
    }

    private fun writeRecentPdfs(context: Context, list: List<LocalPdfDocument>) {
        val array = JSONArray()
        list.forEach { doc ->
            val obj = JSONObject().apply {
                put("uriString", doc.uriString)
                put("displayName", doc.displayName)
                put("sizeBytes", doc.sizeBytes)
                put("pageCount", doc.pageCount)
                put("mimeType", doc.mimeType)
                put("lastOpenedAt", doc.lastOpenedAt)
            }
            array.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_PDFS, array.toString())
            .apply()
    }

    private fun isVirtualDocument(context: Context, uri: Uri): Boolean {
        if (!DocumentsContract.isDocumentUri(context, uri)) return false
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val flags = cursor.getInt(0)
                    (flags and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT) != 0
                } else {
                    false
                }
            } ?: false
        } catch (e: Exception) {
            false
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri, docFile: DocumentFile?): String {
        val docName = docFile?.name
        if (!docName.isNullOrBlank()) return docName

        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query DISPLAY_NAME", e)
        }

        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "مستند PDF"
    }

    private fun resolveFileSize(context: Context, uri: Uri, docFile: DocumentFile?): Long {
        if (uri.scheme == "file") {
            val filePath = uri.path
            if (!filePath.isNullOrBlank()) {
                return java.io.File(filePath).length()
            }
        }

        val docLength = docFile?.length() ?: 0L
        if (docLength > 0L) return docLength

        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx != -1 && !cursor.isNull(idx)) {
                        return cursor.getLong(idx)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query SIZE", e)
        }

        return -1L
    }

    private fun hasPdfHeader(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(5)
                val read = stream.read(header)
                read >= 4 && String(header, 0, 4, Charsets.US_ASCII) == "%PDF"
            } ?: false
        } catch (e: Exception) {
            false
        }
    }

    private fun readPdfPageCount(context: Context, uri: Uri): Int {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("تعذر فتح واصف الملف للـ PDF.")
        return pfd.use { descriptor ->
            if (descriptor.statSize == 0L) return 0
            PdfRenderer(descriptor).use { renderer ->
                renderer.pageCount
            }
        }
    }
}
