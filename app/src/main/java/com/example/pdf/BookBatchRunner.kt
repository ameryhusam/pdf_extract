package com.example.pdf

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.data.local.BookExtractionRepository
import com.example.data.local.ExtractedPageEntity
import com.example.data.local.ExtractedPageStatus
import com.example.data.local.ExtractionJobStatus
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "BookBatchRunner"

data class BatchProgressUpdate(
    val currentBatchPages: List<Int>,
    val statusMessage: String,
    val completedPages: Int,
    val totalPages: Int,
    val failedPages: Int,
    val deviceProfileLabel: String
)

class BookBatchRunner(
    private val pdfRepository: LocalPdfRepository,
    private val extractionRepository: BookExtractionRepository,
    private val structuredModelProvider: () -> GenerativeModel,
    private val localTextExtractor: LocalTextExtractor = LocalTextExtractor()
) {
    suspend fun executeLocalQueue(
        context: Context,
        document: LocalPdfDocument,
        pageQueue: List<Int>,
        chunkSize: Int = 5,
        onProgress: (BatchProgressUpdate) -> Unit
    ) {
        val uri = Uri.parse(document.uriString)
        val pendingQueue = ArrayDeque(pageQueue)
        val jobSnapshot = extractionRepository.getJob(document.uriString)
        var completedCount = jobSnapshot?.completedPages ?: 0
        var failedCount = jobSnapshot?.failedPages ?: 0
        val profileLabel = "استخراج محلي على الجهاز ($chunkSize صفحات/دفعة)"

        try {
            while (pendingQueue.isNotEmpty()) {
                val batchPages = mutableListOf<Int>()
                repeat(chunkSize.coerceAtLeast(1)) {
                    if (pendingQueue.isNotEmpty()) {
                        batchPages.add(pendingQueue.removeFirst())
                    }
                }

                onProgress(
                    BatchProgressUpdate(
                        currentBatchPages = batchPages,
                        statusMessage = "جاري الاستخراج المحلي للصفحات (${batchPages.first()}–${batchPages.last()})...",
                        completedPages = completedCount,
                        totalPages = document.pageCount,
                        failedPages = failedCount,
                        deviceProfileLabel = profileLabel
                    )
                )

                val extractedResults = localTextExtractor.extractPagesLocally(
                    context = context,
                    uri = uri,
                    pageNumbers = batchPages
                )

                val pageEntities = extractedResults.map { res ->
                    ExtractedPageEntity(
                        jobUri = document.uriString,
                        pageNumber = res.pageNumber,
                        status = ExtractedPageStatus.DONE.name,
                        extractedText = res.text,
                        isEmptyPage = res.isEmpty
                    )
                }

                val updatedJob = extractionRepository.savePagesAndRefreshJob(
                    jobUri = document.uriString,
                    pages = pageEntities,
                    statusOverride = if (pendingQueue.isEmpty()) null else ExtractionJobStatus.RUNNING,
                    lastError = null
                )
                completedCount = updatedJob?.completedPages ?: completedCount
                failedCount = updatedJob?.failedPages ?: failedCount

                onProgress(
                    BatchProgressUpdate(
                        currentBatchPages = batchPages,
                        statusMessage = if (pendingQueue.isEmpty()) {
                            "اكتمل الاستخراج المحلي للكتاب"
                        } else {
                            "تم حفظ حتى الصفحة ${batchPages.last()} محلياً"
                        },
                        completedPages = completedCount,
                        totalPages = document.pageCount,
                        failedPages = failedCount,
                        deviceProfileLabel = profileLabel
                    )
                )
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                extractionRepository.markJobStatus(
                    jobUri = document.uriString,
                    status = ExtractionJobStatus.PAUSED,
                    lastError = null
                )
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Local batch runner failed", e)
            withContext(NonCancellable) {
                extractionRepository.markJobStatus(
                    jobUri = document.uriString,
                    status = ExtractionJobStatus.FAILED,
                    lastError = e.localizedMessage ?: "فشل الاستخراج المحلي."
                )
            }
            throw e
        }
    }

    suspend fun executeQueue(
        context: Context,
        document: LocalPdfDocument,
        mode: PdfAnalysisMode,
        pageQueue: List<Int>,
        profile: DeviceBatchProfile,
        onProgress: (BatchProgressUpdate) -> Unit
    ) {
        val uri = Uri.parse(document.uriString)
        val pendingQueue = ArrayDeque(pageQueue)
        val jobSnapshot = extractionRepository.getJob(document.uriString)
        var completedCount = jobSnapshot?.completedPages ?: 0
        var failedCount = jobSnapshot?.failedPages ?: 0

        try {
            while (pendingQueue.isNotEmpty()) {
                val requestedBatch = mutableListOf<Int>()
                repeat(profile.batchSize) {
                    if (pendingQueue.isNotEmpty()) {
                        requestedBatch.add(pendingQueue.removeFirst())
                    }
                }

                onProgress(
                    BatchProgressUpdate(
                        currentBatchPages = requestedBatch,
                        statusMessage = "جاري تجهيز الصفحات (${requestedBatch.first()}–${requestedBatch.last()})...",
                        completedPages = completedCount,
                        totalPages = document.pageCount,
                        failedPages = failedCount,
                        deviceProfileLabel = profile.profileLabelAr
                    )
                )

                val renderedBatch = pdfRepository.renderPagesWithByteBudget(
                    context = context,
                    uri = uri,
                    pageNumbers = requestedBatch,
                    targetWidth = profile.targetWidth,
                    jpegQuality = profile.jpegQuality
                )

                // Push any pages deferred by the 7 MB byte budget back to the front of the queue
                if (renderedBatch.deferredPageNumbers.isNotEmpty()) {
                    for (deferredPage in renderedBatch.deferredPageNumbers.asReversed()) {
                        pendingQueue.addFirst(deferredPage)
                    }
                }

                val activePages = renderedBatch.renderedPages
                if (activePages.isEmpty()) continue
                val activePageNumbers = activePages.map { it.pageNumber }

                onProgress(
                    BatchProgressUpdate(
                        currentBatchPages = activePageNumbers,
                        statusMessage = "جاري استخراج النص بدقة للصفحات (${activePageNumbers.first()}–${activePageNumbers.last()})...",
                        completedPages = completedCount,
                        totalPages = document.pageCount,
                        failedPages = failedCount,
                        deviceProfileLabel = profile.profileLabelAr
                    )
                )

                val outcome = processRenderedBatchWithFallback(
                    documentName = document.displayName,
                    mode = mode,
                    renderedPages = activePages
                ).map { it.copy(jobUri = document.uriString) }

                val updatedJob = extractionRepository.savePagesAndRefreshJob(
                    jobUri = document.uriString,
                    pages = outcome,
                    statusOverride = if (pendingQueue.isEmpty()) null else ExtractionJobStatus.RUNNING,
                    lastError = outcome.firstOrNull { it.status == ExtractedPageStatus.FAILED.name }?.errorMessage
                )
                completedCount = updatedJob?.completedPages ?: completedCount
                failedCount = updatedJob?.failedPages ?: failedCount

                onProgress(
                    BatchProgressUpdate(
                        currentBatchPages = activePageNumbers,
                        statusMessage = if (pendingQueue.isEmpty()) {
                            "اكتملت معالجة الدفعات"
                        } else {
                            "تم حفظ حتى الصفحة ${activePageNumbers.last()} في قاعدة البيانات"
                        },
                        completedPages = completedCount,
                        totalPages = document.pageCount,
                        failedPages = failedCount,
                        deviceProfileLabel = profile.profileLabelAr
                    )
                )
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                extractionRepository.markJobStatus(
                    jobUri = document.uriString,
                    status = ExtractionJobStatus.PAUSED,
                    lastError = null
                )
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Batch runner failed unexpectedly", e)
            withContext(NonCancellable) {
                extractionRepository.markJobStatus(
                    jobUri = document.uriString,
                    status = ExtractionJobStatus.FAILED,
                    lastError = e.localizedMessage ?: "فشلت المعالجة التلقائية."
                )
            }
            throw e
        }
    }

    private suspend fun processRenderedBatchWithFallback(
        documentName: String,
        mode: PdfAnalysisMode,
        renderedPages: List<LocalPdfRepository.RenderedPdfPage>
    ): List<ExtractedPageEntity> {
        val pageNumbers = renderedPages.map { it.pageNumber }
        val prompt = AdaptiveBatchSizer.buildStructuredBatchPrompt(documentName, mode, pageNumbers)

        return try {
            val response = withTimeout(60_000L) {
                structuredModelProvider().generateContent(
                    content {
                        renderedPages.forEach { page ->
                            inlineData(page.jpegBytes, "image/jpeg")
                        }
                        text(prompt)
                    }
                )
            }
            val jsonText = response.text ?: throw IllegalStateException("أرجع النموذج استجابة فارغة.")
            val parsed = AdaptiveBatchSizer.parseBatchExtractionJson(jsonText, pageNumbers)

            val results = mutableListOf<ExtractedPageEntity>()
            parsed.parsedPages.forEach { pageResult ->
                results.add(
                    ExtractedPageEntity(
                        jobUri = "", // filled by caller helper below
                        pageNumber = pageResult.pageNumber,
                        status = ExtractedPageStatus.DONE.name,
                        extractedText = pageResult.text,
                        isEmptyPage = pageResult.isEmpty
                    )
                )
            }

            // If some pages in a multi-page batch were omitted by the model, retry missing pages individually
            if (parsed.missingPageNumbers.isNotEmpty()) {
                val missingSet = parsed.missingPageNumbers.toSet()
                val missingRendered = renderedPages.filter { it.pageNumber in missingSet }
                if (renderedPages.size > 1) {
                    missingRendered.forEach { singlePage ->
                        results.addAll(
                            processRenderedBatchWithFallback(documentName, mode, listOf(singlePage))
                        )
                    }
                } else {
                    missingRendered.forEach { singlePage ->
                        results.add(
                            ExtractedPageEntity(
                                jobUri = "",
                                pageNumber = singlePage.pageNumber,
                                status = ExtractedPageStatus.FAILED.name,
                                errorMessage = "لم يتم إرجاع نص لهذه الصفحة من النموذج."
                            )
                        )
                    }
                }
            }

            results
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Batch $pageNumbers failed (${e.javaClass.simpleName}): ${e.message}")
            if (renderedPages.size > 1) {
                // Adaptive split: divide batch in half (down to single pages) for resilience and accuracy
                val mid = renderedPages.size / 2
                val firstHalf = processRenderedBatchWithFallback(
                    documentName,
                    mode,
                    renderedPages.subList(0, mid)
                )
                val secondHalf = processRenderedBatchWithFallback(
                    documentName,
                    mode,
                    renderedPages.subList(mid, renderedPages.size)
                )
                firstHalf + secondHalf
            } else {
                val errorMessage = when (e) {
                    is TimeoutCancellationException -> "انتهت مهلة الصفحة ${pageNumbers.first()} (60 ثانية)."
                    else -> e.localizedMessage ?: "تعذر تحليل الصفحة ${pageNumbers.first()}."
                }
                renderedPages.map { page ->
                    ExtractedPageEntity(
                        jobUri = "",
                        pageNumber = page.pageNumber,
                        status = ExtractedPageStatus.FAILED.name,
                        errorMessage = errorMessage
                    )
                }
            }
        }
    }
}
