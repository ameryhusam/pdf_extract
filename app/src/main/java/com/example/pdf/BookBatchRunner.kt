package com.example.pdf

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.data.local.BookExtractionRepository
import com.example.data.local.ExtractedPageEntity
import com.example.data.local.ExtractedPageStatus
import com.example.data.local.ExtractionJobStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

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
        var inFlightBatchPages = emptyList<Int>()
        val profileLabel = "استخراج محلي على الجهاز ($chunkSize صفحات/دفعة)"

        try {
            while (pendingQueue.isNotEmpty()) {
                val batchPages = mutableListOf<Int>()
                repeat(chunkSize.coerceAtLeast(1)) {
                    if (pendingQueue.isNotEmpty()) {
                        batchPages.add(pendingQueue.removeFirst())
                    }
                }

                inFlightBatchPages = batchPages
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

                val extractedPageNumbers = extractedResults.map { it.pageNumber }
                if (extractedPageNumbers != batchPages) {
                    throw IOException(
                        "لم تُستخرج جميع صفحات الدفعة المطلوبة. المطلوب: $batchPages، والمستخرج: $extractedPageNumbers"
                    )
                }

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
                inFlightBatchPages = emptyList()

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
                val errorMessage = e.localizedMessage ?: "فشل الاستخراج المحلي."
                if (inFlightBatchPages.isNotEmpty()) {
                    val failedEntities = inFlightBatchPages.map { pageNumber ->
                        ExtractedPageEntity(
                            jobUri = document.uriString,
                            pageNumber = pageNumber,
                            status = ExtractedPageStatus.FAILED.name,
                            extractedText = "",
                            isEmptyPage = false
                        )
                    }
                    extractionRepository.savePagesAndRefreshJob(
                        jobUri = document.uriString,
                        pages = failedEntities,
                        statusOverride = ExtractionJobStatus.FAILED,
                        lastError = errorMessage
                    )
                } else {
                    extractionRepository.markJobStatus(
                        jobUri = document.uriString,
                        status = ExtractionJobStatus.FAILED,
                        lastError = errorMessage
                    )
                }
            }
            throw e
        }
    }

}
