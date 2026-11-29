package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BookExtractionDatabase
import com.example.data.local.BookExtractionJobEntity
import com.example.data.local.BookExtractionRepository
import com.example.data.local.ExtractedPageEntity
import com.example.data.local.ExtractedPageStatus
import com.example.data.local.ExtractionJobStatus
import com.example.pdf.LocalPdfDocument
import com.example.pdf.PdfAnalysisMode
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BookExtractionDaoTest {

    private lateinit var context: Context
    private lateinit var database: BookExtractionDatabase
    private lateinit var repository: BookExtractionRepository

    private val sampleDoc = LocalPdfDocument(
        uriString = "content://docs/large_book.pdf",
        displayName = "تاريخ_الأدب.pdf",
        sizeBytes = 64L * 1024L * 1024L,
        pageCount = 5
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(
            context,
            BookExtractionDatabase::class.java
        )
            .allowMainThreadQueries()
            .build()
        repository = BookExtractionRepository(database.bookExtractionDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `initializeOrResumeJob creates pending rows for all pages and resumes without overwriting done pages`() = runTest {
        val initialJob = repository.initializeOrResumeJob(
            document = sampleDoc,
            mode = PdfAnalysisMode.EXTRACT_TEXT,
            batchSize = 3
        )
        assertEquals(5, initialJob.totalPages)
        assertEquals(ExtractionJobStatus.RUNNING.name, initialJob.status)
        assertEquals(listOf(1, 2, 3, 4, 5), repository.getRemainingPageNumbers(sampleDoc.uriString))

        // Save batch of pages 1..3 (with page 2 empty, page 3 failed)
        val afterFirstBatch = repository.savePagesAndRefreshJob(
            jobUri = sampleDoc.uriString,
            pages = listOf(
                ExtractedPageEntity(
                    jobUri = sampleDoc.uriString,
                    pageNumber = 1,
                    status = ExtractedPageStatus.DONE.name,
                    extractedText = "مقدمة الكتاب"
                ),
                ExtractedPageEntity(
                    jobUri = sampleDoc.uriString,
                    pageNumber = 2,
                    status = ExtractedPageStatus.DONE.name,
                    extractedText = "",
                    isEmptyPage = true
                ),
                ExtractedPageEntity(
                    jobUri = sampleDoc.uriString,
                    pageNumber = 3,
                    status = ExtractedPageStatus.FAILED.name,
                    errorMessage = "Timeout"
                )
            ),
            statusOverride = ExtractionJobStatus.PAUSED
        )!!

        assertEquals(2, afterFirstBatch.completedPages)
        assertEquals(1, afterFirstBatch.failedPages)
        assertEquals(ExtractionJobStatus.PAUSED.name, afterFirstBatch.status)
        assertEquals(listOf(3, 4, 5), repository.getRemainingPageNumbers(sampleDoc.uriString))
        assertEquals(listOf(3), repository.getFailedPageNumbers(sampleDoc.uriString))

        // Resume job and confirm DONE pages are preserved
        val resumed = repository.initializeOrResumeJob(
            document = sampleDoc,
            mode = PdfAnalysisMode.EXTRACT_TEXT,
            batchSize = 2
        )
        assertEquals(2, resumed.completedPages)
        assertEquals(1, resumed.failedPages)
        assertEquals(2, resumed.batchSize)
        assertEquals(listOf(3, 4, 5), repository.getRemainingPageNumbers(sampleDoc.uriString))

        // Finish remaining pages 3, 4, 5 -> status becomes COMPLETED automatically
        val finished = repository.savePagesAndRefreshJob(
            jobUri = sampleDoc.uriString,
            pages = listOf(
                ExtractedPageEntity(sampleDoc.uriString, 3, ExtractedPageStatus.DONE.name, "النص الثالث"),
                ExtractedPageEntity(sampleDoc.uriString, 4, ExtractedPageStatus.DONE.name, "النص الرابع"),
                ExtractedPageEntity(sampleDoc.uriString, 5, ExtractedPageStatus.DONE.name, "النص الخامس")
            )
        )!!
        assertEquals(5, finished.completedPages)
        assertEquals(0, finished.failedPages)
        assertEquals(ExtractionJobStatus.COMPLETED.name, finished.status)
        assertTrue(repository.getRemainingPageNumbers(sampleDoc.uriString).isEmpty())
    }

    @Test
    fun `resetJob deletes job and cascades to extracted pages`() = runTest {
        repository.initializeOrResumeJob(sampleDoc, PdfAnalysisMode.EXTRACT_TEXT, 4)
        repository.resetJob(sampleDoc.uriString)

        assertNull(repository.getJob(sampleDoc.uriString))
        assertTrue(database.bookExtractionDao().getPages(sampleDoc.uriString).isEmpty())
    }

    @Test
    fun `buildMergedBookText orders pages and formats plain text and markdown correctly`() {
        val job = BookExtractionJobEntity(
            uriString = sampleDoc.uriString,
            displayName = "كتاب_النحو.pdf",
            sizeBytes = 1024L,
            totalPages = 3,
            modeName = PdfAnalysisMode.EXTRACT_TEXT.name,
            batchSize = 3
        )
        val pages = listOf(
            ExtractedPageEntity(job.uriString, 3, ExtractedPageStatus.DONE.name, "الخاتمة"),
            ExtractedPageEntity(job.uriString, 1, ExtractedPageStatus.DONE.name, "الباب الأول"),
            ExtractedPageEntity(job.uriString, 2, ExtractedPageStatus.DONE.name, "", isEmptyPage = true)
        )

        val plain = BookExtractionRepository.buildMergedBookText(job, pages, asMarkdown = false)
        assertTrue(plain.contains("كتاب_النحو.pdf"))
        assertTrue(plain.contains("--- صفحة 1 ---\nالباب الأول"))
        assertTrue(plain.contains("--- صفحة 2 ---\n[صفحة فارغة أو بدون نص]"))
        assertTrue(plain.indexOf("--- صفحة 1 ---") < plain.indexOf("--- صفحة 2 ---"))
        assertTrue(plain.indexOf("--- صفحة 2 ---") < plain.indexOf("--- صفحة 3 ---"))

        val markdown = BookExtractionRepository.buildMergedBookText(job, pages, asMarkdown = true)
        assertTrue(markdown.startsWith("# كتاب_النحو.pdf"))
        assertTrue(markdown.contains("## صفحة 1"))
        assertTrue(markdown.contains("## صفحة 3"))
        assertFalse(markdown.contains("--- صفحة 1 ---"))
    }

    @Test
    fun `exportToUri writes UTF-8 merged content to destination Uri`() = runTest {
        repository.initializeOrResumeJob(sampleDoc, PdfAnalysisMode.EXTRACT_TEXT, 2)
        repository.savePagesAndRefreshJob(
            jobUri = sampleDoc.uriString,
            pages = listOf(
                ExtractedPageEntity(sampleDoc.uriString, 1, ExtractedPageStatus.DONE.name, "الفصل الأول: اللغة العربية")
            )
        )
        val outFile = File(context.cacheDir, "exported_book.md")
        val charsWritten = repository.exportToUri(
            context = context,
            jobUri = sampleDoc.uriString,
            destUri = Uri.fromFile(outFile),
            asMarkdown = true
        )
        val fileContent = outFile.readText(Charsets.UTF_8)
        assertEquals(fileContent.length, charsWritten)
        assertTrue(fileContent.contains("# تاريخ_الأدب.pdf"))
        assertTrue(fileContent.contains("الفصل الأول: اللغة العربية"))
    }
}
