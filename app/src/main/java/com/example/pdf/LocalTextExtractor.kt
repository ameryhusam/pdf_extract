package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.Normalizer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "LocalTextExtractor"

fun interface LocalImageOcrEngine {
    suspend fun recognizeText(bitmap: Bitmap): String
}

class MlKitLocalImageOcrEngine : LocalImageOcrEngine {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun recognizeText(bitmap: Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(image).awaitTask()
        return visionText.text.trim()
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { result ->
        if (continuation.isActive) continuation.resume(result)
    }
    addOnFailureListener { exception ->
        if (continuation.isActive) continuation.resumeWithException(exception)
    }
    addOnCanceledListener {
        continuation.cancel()
    }
}

data class LocalPageExtractionResult(
    val pageNumber: Int,
    val text: String,
    val usedOcrFallback: Boolean,
    val isEmpty: Boolean
)

data class LocalImageOcrResult(
    val text: String,
    val hasDetectedText: Boolean
)

class LocalTextExtractor(
    private val pdfRepository: LocalPdfRepository = LocalPdfRepository(),
    private val imageOcrEngine: LocalImageOcrEngine = MlKitLocalImageOcrEngine(),
    private val pageRenderer: suspend (Context, Uri, Int, Int) -> Bitmap? = { ctx, u, pageIdx, width ->
        pdfRepository.renderPdfPage(ctx, u, pageIdx, width)
    }
) {
    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInitialized(context: Context) {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    runCatching {
                        PDFBoxResourceLoader.init(context.applicationContext)
                    }.onFailure { err ->
                        Log.w(TAG, "PDFBoxResourceLoader.init skipped: ${err.message}")
                    }
                    pdfBoxInitialized = true
                }
            }
        }
    }

    suspend fun extractPagesLocally(
        context: Context,
        uri: Uri,
        pageNumbers: List<Int>,
        onPageProcessed: ((currentIndex: Int, totalCount: Int, pageNumber: Int) -> Unit)? = null
    ): List<LocalPageExtractionResult> = withContext(Dispatchers.IO) {
        if (pageNumbers.isEmpty()) return@withContext emptyList()
        ensurePdfBoxInitialized(context)

        val results = mutableListOf<LocalPageExtractionResult>()

        context.contentResolver.openInputStream(uri)?.use { stream ->
            PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                }
                val totalPages = document.numberOfPages

                for ((index, pageNumber) in pageNumbers.withIndex()) {
                    coroutineContext.ensureActive()
                    if (pageNumber < 1 || pageNumber > totalPages) continue

                    stripper.startPage = pageNumber
                    stripper.endPage = pageNumber
                    val rawPdfText = runCatching { stripper.getText(document) }.getOrDefault("")
                    val normalizedEmbedded = normalizeExtractedPdfText(rawPdfText)

                    if (normalizedEmbedded.isNotBlank()) {
                        results.add(
                            LocalPageExtractionResult(
                                pageNumber = pageNumber,
                                text = normalizedEmbedded,
                                usedOcrFallback = false,
                                isEmpty = false
                            )
                        )
                    } else {
                        // Page has no embedded text layer (likely scanned). Fall back to local on-device OCR.
                        val bitmap = pageRenderer(
                            context,
                            uri,
                            pageNumber - 1,
                            1440
                        )
                        val ocrText = if (bitmap != null) {
                            try {
                                normalizeExtractedPdfText(imageOcrEngine.recognizeText(bitmap))
                            } catch (e: Exception) {
                                Log.w(TAG, "Local OCR failed on page $pageNumber: ${e.message}")
                                ""
                            } finally {
                                bitmap.recycle()
                            }
                        } else {
                            ""
                        }

                        if (ocrText.isNotBlank()) {
                            results.add(
                                LocalPageExtractionResult(
                                    pageNumber = pageNumber,
                                    text = ocrText,
                                    usedOcrFallback = true,
                                    isEmpty = false
                                )
                            )
                        } else {
                            results.add(
                                LocalPageExtractionResult(
                                    pageNumber = pageNumber,
                                    text = "",
                                    usedOcrFallback = true,
                                    isEmpty = true
                                )
                            )
                        }
                    }

                    onPageProcessed?.invoke(index + 1, pageNumbers.size, pageNumber)
                }
            }
        } ?: throw IOException("تعذر فتح مجرى القراءة لملف الـ PDF.")

        results
    }

    suspend fun extractOutlineTocLocally(
        context: Context,
        uri: Uri,
        maxFallbackPagesToScan: Int = 12
    ): String = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized(context)

        context.contentResolver.openInputStream(uri)?.use { stream ->
            PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val outline = document.documentCatalog?.documentOutline
                val bookmarkLines = mutableListOf<String>()
                if (outline != null) {
                    collectOutlineItems(document, outline.firstChild, depth = 0, out = bookmarkLines)
                }

                if (bookmarkLines.isNotEmpty()) {
                    return@withContext buildString {
                        appendLine("فهرس المحتويات المضمّن (استخراج محلي):")
                        appendLine()
                        bookmarkLines.forEach { appendLine(it) }
                    }.trimEnd()
                }

                // Fallback: scan opening pages' embedded text for headings / contents lines
                val totalToScan = minOf(document.numberOfPages, maxFallbackPagesToScan)
                val stripper = PDFTextStripper().apply { sortByPosition = true }
                val candidateHeadings = mutableListOf<String>()

                for (pageNum in 1..totalToScan) {
                    coroutineContext.ensureActive()
                    stripper.startPage = pageNum
                    stripper.endPage = pageNum
                    val text = normalizeExtractedPdfText(runCatching { stripper.getText(document) }.getOrDefault(""))
                    if (text.isBlank()) continue

                    text.lineSequence()
                        .map { it.trim() }
                        .filter { line -> isLikelyTocOrHeadingLine(line) }
                        .forEach { heading ->
                            candidateHeadings.add("• [ص $pageNum] $heading")
                        }
                }

                if (candidateHeadings.isNotEmpty()) {
                    return@withContext buildString {
                        appendLine("العناوين وبنود الفهرس المستخرجة من أول $totalToScan صفحات:")
                        appendLine()
                        candidateHeadings.distinct().take(80).forEach { appendLine(it) }
                    }.trimEnd()
                }

                "لم يتم العثور على فهرس علامات مرجعية أو طبقة نصية للعناوين في هذا الملف (قد يكون ملفاً مصوّراً باللغة العربية). لا يتوفر استخراج الفهرس من الصفحات العربية المصوّرة في الوضع المحلي الحالي."
            }
        } ?: throw IOException("تعذر فتح مجرى القراءة لملف الـ PDF.")
    }

    suspend fun extractImageTextLocally(
        context: Context,
        uri: Uri
    ): LocalImageOcrResult = withContext(Dispatchers.IO) {
        val bitmap = decodeSampledBitmap(context, uri, maxDimension = 2048)
            ?: throw IllegalStateException("تعذر قراءة الصورة من الذاكرة.")

        try {
            val recognized = normalizeExtractedPdfText(imageOcrEngine.recognizeText(bitmap))
            if (recognized.isNotBlank()) {
                LocalImageOcrResult(text = recognized, hasDetectedText = true)
            } else {
                LocalImageOcrResult(
                    text = "لم يتم اكتشاف نص إنجليزي/لاتيني واضح في هذه الصورة.\n\nملاحظة: محرك التعرف الضوئي المحلي (ML Kit) بدون إنترنت يدعم النصوص الإنجليزية والأحرف اللاتينية فقط؛ لقراءة النصوص العربية المصوّرة وتشكيلها بدقة، استخدم زر «استخراج النص مع التشكيل الكامل» بالذكاء الاصطناعي.",
                    hasDetectedText = false
                )
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun collectOutlineItems(
        document: PDDocument,
        firstItem: PDOutlineItem?,
        depth: Int,
        out: MutableList<String>
    ) {
        var current = firstItem
        val indent = "  ".repeat(depth.coerceAtMost(4))
        while (current != null && out.size < 300) {
            val title = normalizeExtractedPdfText(current.title.orEmpty())
            val destPage = runCatching { current.findDestinationPage(document) }.getOrNull()
            val pageNumber = if (destPage != null) {
                val idx = document.pages.indexOf(destPage)
                if (idx >= 0) idx + 1 else null
            } else {
                null
            }
            if (title.isNotBlank()) {
                val pageSuffix = if (pageNumber != null) " — صفحة $pageNumber" else ""
                out.add("$indent• $title$pageSuffix")
            }
            if (current.hasChildren()) {
                collectOutlineItems(document, current.firstChild, depth + 1, out)
            }
            current = current.nextSibling
        }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val rawWidth = bounds.outWidth
        val rawHeight = bounds.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) {
            return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }

        var sampleSize = 1
        while ((rawWidth / sampleSize) > maxDimension || (rawHeight / sampleSize) > maxDimension) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        }
    }

    companion object {
        fun normalizeExtractedPdfText(raw: String): String {
            if (raw.isBlank()) return ""
            // NFKC converts Arabic Presentation Forms (FE70..FEFF / FB50..FDFF) to standard Unicode Arabic
            val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            return normalized
                .replace("\r\n", "\n")
                .replace('\u00A0', ' ')
                .lines()
                .map { it.trimEnd() }
                .joinToString("\n")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }

        fun isLikelyTocOrHeadingLine(line: String): Boolean {
            if (line.length !in 3..120) return false
            val lower = line.lowercase()
            val keywords = listOf(
                "فهرس", "المحتويات", "الفصل", "الباب", "المبحث", "المقدمة", "الخاتمة",
                "table of contents", "contents", "chapter ", "section ", "part "
            )
            return keywords.any { lower.contains(it) }
        }

        fun formatLocalRangeSummary(results: List<LocalPageExtractionResult>): String {
            if (results.isEmpty()) return ""
            val nonEmpty = results.filter { !it.isEmpty && it.text.isNotBlank() }
            if (nonEmpty.isEmpty()) {
                return "لم يُعثر على طبقة نصية رقمية أو نص إنجليزي مقروء في هذه الصفحات (قد تكون صفحات عربية مصوّرة بالكامل).\n\nتلميح: يدعم الاستخراج المحلي النصوص العربية والإنجليزية في ملفات PDF النصية، والنصوص الإنجليزية في الصفحات المصوّرة. الصفحات العربية المصوّرة تحتاج إلى محرك OCR عربي محلي غير مضاف في هذه المرحلة."
            }
            return buildString {
                results.forEach { page ->
                    appendLine("--- صفحة ${page.pageNumber} ---")
                    if (page.isEmpty || page.text.isBlank()) {
                        appendLine("[صفحة مصوّرة بدون نص إنجليزي/رقمي مقروء محلياً]")
                    } else {
                        appendLine(page.text)
                    }
                    appendLine()
                }
            }.trimEnd()
        }
    }
}
