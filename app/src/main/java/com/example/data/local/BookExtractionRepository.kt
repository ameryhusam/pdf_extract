package com.example.data.local

import android.content.Context
import android.net.Uri
import com.example.export.DocumentExporter
import com.example.export.ExportFileFormat
import com.example.pdf.LocalPdfDocument
import com.example.pdf.PdfAnalysisMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.IOException

class BookExtractionRepository(
    private val dao: BookExtractionDao
) {
    fun observeJob(uriString: String): Flow<BookExtractionJobEntity?> = dao.observeJob(uriString)

    fun observePages(uriString: String): Flow<List<ExtractedPageEntity>> = dao.observePages(uriString)

    suspend fun getJob(uriString: String): BookExtractionJobEntity? = dao.getJob(uriString)

    suspend fun initializeOrResumeJob(
        document: LocalPdfDocument,
        mode: PdfAnalysisMode,
        batchSize: Int
    ): BookExtractionJobEntity {
        val existing = dao.getJob(document.uriString)
        val existingPages = if (existing != null) dao.getPages(document.uriString) else emptyList()

        if (existing != null &&
            existing.totalPages == document.pageCount &&
            existing.modeName == mode.name &&
            existingPages.size == document.pageCount
        ) {
            val doneCount = existingPages.count { it.status == ExtractedPageStatus.DONE.name }
            val failedCount = existingPages.count { it.status == ExtractedPageStatus.FAILED.name }
            val updatedJob = existing.copy(
                batchSize = batchSize,
                status = ExtractionJobStatus.RUNNING.name,
                completedPages = doneCount,
                failedPages = failedCount,
                lastError = null,
                updatedAt = System.currentTimeMillis()
            )
            dao.updateJob(updatedJob)
            return updatedJob
        }

        if (existing != null) {
            dao.deleteJob(document.uriString)
        }

        val job = BookExtractionJobEntity(
            uriString = document.uriString,
            displayName = document.displayName,
            sizeBytes = document.sizeBytes,
            totalPages = document.pageCount,
            modeName = mode.name,
            batchSize = batchSize,
            status = ExtractionJobStatus.RUNNING.name
        )
        dao.insertJobIfAbsent(job)

        val pendingPages = (1..document.pageCount).map { pageNum ->
            ExtractedPageEntity(
                jobUri = document.uriString,
                pageNumber = pageNum,
                status = ExtractedPageStatus.PENDING.name
            )
        }
        dao.upsertPages(pendingPages)
        return job
    }

    suspend fun getRemainingPageNumbers(jobUri: String): List<Int> =
        dao.getRemainingPageNumbers(jobUri)

    suspend fun getFailedPageNumbers(jobUri: String): List<Int> =
        dao.getFailedPageNumbers(jobUri)

    suspend fun savePagesAndRefreshJob(
        jobUri: String,
        pages: List<ExtractedPageEntity>,
        statusOverride: ExtractionJobStatus? = null,
        lastError: String? = null
    ): BookExtractionJobEntity? {
        if (pages.isNotEmpty()) {
            dao.upsertPages(pages)
        }
        val job = dao.getJob(jobUri) ?: return null
        val doneCount = dao.countPagesByStatus(jobUri, ExtractedPageStatus.DONE.name)
        val failedCount = dao.countPagesByStatus(jobUri, ExtractedPageStatus.FAILED.name)

        val nextStatus = statusOverride ?: when {
            doneCount >= job.totalPages -> ExtractionJobStatus.COMPLETED
            failedCount > 0 && (doneCount + failedCount) >= job.totalPages -> ExtractionJobStatus.FAILED
            else -> ExtractionJobStatus.RUNNING
        }

        val updated = job.copy(
            status = nextStatus.name,
            completedPages = doneCount,
            failedPages = failedCount,
            lastError = lastError,
            updatedAt = System.currentTimeMillis()
        )
        dao.updateJob(updated)
        return updated
    }

    suspend fun markJobStatus(
        jobUri: String,
        status: ExtractionJobStatus,
        lastError: String? = null
    ) {
        val doneCount = dao.countPagesByStatus(jobUri, ExtractedPageStatus.DONE.name)
        val failedCount = dao.countPagesByStatus(jobUri, ExtractedPageStatus.FAILED.name)
        dao.updateJobState(
            uriString = jobUri,
            status = status.name,
            completedPages = doneCount,
            failedPages = failedCount,
            lastError = lastError
        )
    }

    suspend fun resetJob(uriString: String) {
        dao.deleteJob(uriString)
    }

    suspend fun getMergedText(jobUri: String, asMarkdown: Boolean): String {
        val job = dao.getJob(jobUri) ?: return ""
        val pages = dao.getPages(jobUri)
        return buildMergedBookText(job, pages, asMarkdown)
    }

    suspend fun exportToUri(
        context: Context,
        jobUri: String,
        destUri: Uri,
        asMarkdown: Boolean
    ): Int = exportToUri(
        context = context,
        jobUri = jobUri,
        destUri = destUri,
        format = if (asMarkdown) ExportFileFormat.MARKDOWN else ExportFileFormat.TXT
    )

    suspend fun exportToUri(
        context: Context,
        jobUri: String,
        destUri: Uri,
        format: ExportFileFormat
    ): Int = withContext(Dispatchers.IO) {
        val job = dao.getJob(jobUri) ?: throw IOException("لا توجد بيانات استخراج لهذا الكتاب.")
        val pages = dao.getPages(jobUri)
        val content = buildMergedBookText(
            job = job,
            pages = pages,
            asMarkdown = format == ExportFileFormat.MARKDOWN
        )
        DocumentExporter.exportTextToUri(
            context = context,
            destUri = destUri,
            title = job.displayName,
            content = content,
            format = format
        )
    }

    suspend fun prepareShareBookFile(
        context: Context,
        jobUri: String,
        format: ExportFileFormat
    ): Uri = withContext(Dispatchers.IO) {
        val job = dao.getJob(jobUri) ?: throw IOException("لا توجد بيانات استخراج للمشاركة.")
        val pages = dao.getPages(jobUri)
        val content = buildMergedBookText(
            job = job,
            pages = pages,
            asMarkdown = format == ExportFileFormat.MARKDOWN
        )
        DocumentExporter.createShareableFileUri(
            context = context,
            baseFileName = job.displayName,
            title = job.displayName,
            content = content,
            format = format
        )
    }

    companion object {
        fun buildMergedBookText(
            job: BookExtractionJobEntity,
            pages: List<ExtractedPageEntity>,
            asMarkdown: Boolean
        ): String {
            val donePages = pages
                .filter { it.status == ExtractedPageStatus.DONE.name }
                .sortedBy { it.pageNumber }
            if (donePages.isEmpty()) return ""

            return buildString {
                if (asMarkdown) {
                    appendLine("# ${job.displayName}")
                    appendLine()
                    appendLine("- الصفحات المستخرجة: ${donePages.size} من ${job.totalPages}")
                    appendLine()
                    appendLine("---")
                    appendLine()
                } else {
                    appendLine(job.displayName)
                    appendLine("الصفحات المستخرجة: ${donePages.size} من ${job.totalPages}")
                    appendLine("=".repeat(32))
                    appendLine()
                }

                donePages.forEach { page ->
                    if (asMarkdown) {
                        appendLine("## صفحة ${page.pageNumber}")
                        appendLine()
                    } else {
                        appendLine("--- صفحة ${page.pageNumber} ---")
                    }
                    if (page.isEmptyPage && page.extractedText.isBlank()) {
                        appendLine("[صفحة فارغة أو بدون نص]")
                    } else {
                        appendLine(page.extractedText.trim())
                    }
                    appendLine()
                }
            }.trimEnd()
        }
    }
}
