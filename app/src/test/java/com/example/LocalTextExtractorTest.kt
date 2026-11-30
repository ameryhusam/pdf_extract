package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BookExtractionDatabase
import com.example.data.local.BookExtractionRepository
import com.example.data.local.ExtractedPageStatus
import com.example.data.local.ExtractionJobStatus
import com.example.pdf.BookBatchRunner
import com.example.pdf.LocalImageOcrEngine
import com.example.pdf.LocalPdfDocument
import com.example.pdf.LocalPdfRepository
import com.example.pdf.LocalTextExtractor
import com.example.pdf.PdfAnalysisMode
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalTextExtractorTest {

    private lateinit var context: Context
    private lateinit var database: BookExtractionDatabase
    private lateinit var extractionRepo: BookExtractionRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        database = Room.inMemoryDatabaseBuilder(context, BookExtractionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        extractionRepo = BookExtractionRepository(database.bookExtractionDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `normalizeExtractedPdfText converts Arabic presentation forms and preserves diacritics`() {
        // \uFEFB is Arabic ligature LAM WITH ALEF ISOLATED FORM; diacritics must remain intact
        val raw = "مُحَمَّدٌ\u00A0\uFEFB\r\n\r\n\r\nالنهاية   "
        val normalized = LocalTextExtractor.normalizeExtractedPdfText(raw)
        assertTrue(normalized.contains("مُحَمَّدٌ"))
        assertTrue(normalized.contains("لا"))
        assertFalse(normalized.contains("\r"))
        assertFalse(normalized.contains("\n\n\n"))
    }

    @Test
    fun `extractPagesLocally extracts embedded PDF text and falls back to OCR for blank scanned pages`() = runTest {
        val pdfFile = createSamplePdf(includeOutline = false)
        var ocrCalls = 0
        val extractor = LocalTextExtractor(
            pdfRepository = LocalPdfRepository(),
            imageOcrEngine = LocalImageOcrEngine { _, _ ->
                ocrCalls++
                "الصفحة المصوّرة الثانية — Scanned English Page Two"
            },
            pageRenderer = { _, _, _, _ -> Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) }
        )

        val results = extractor.extractPagesLocally(
            context = context,
            uri = Uri.fromFile(pdfFile),
            pageNumbers = listOf(1, 2)
        )

        assertEquals(2, results.size)
        assertEquals(1, results[0].pageNumber)
        assertTrue(results[0].text.contains("Hello Offline PDF Page One"))
        assertFalse(results[0].usedOcrFallback)
        assertFalse(results[0].isEmpty)

        assertEquals(2, results[1].pageNumber)
        assertEquals("الصفحة المصوّرة الثانية — Scanned English Page Two", results[1].text)
        assertTrue(results[1].usedOcrFallback)
        assertEquals(1, ocrCalls)
    }

    @Test
    fun `extractOutlineTocLocally extracts embedded PDF bookmarks with page numbers`() = runTest {
        val pdfFile = createSamplePdf(includeOutline = true)
        val extractor = LocalTextExtractor()

        val toc = extractor.extractOutlineTocLocally(context, Uri.fromFile(pdfFile))
        assertTrue(toc.contains("Chapter 1: Introduction — صفحة 1"))
        assertTrue(toc.contains("Chapter 2: Scanned Appendix — صفحة 2"))
    }

    @Test
    fun `extractOutlineTocLocally uses Arabic OCR for scanned opening pages`() = runTest {
        val pdfFile = createSamplePdf(includeOutline = false)
        var ocrCalls = 0
        val extractor = LocalTextExtractor(
            imageOcrEngine = LocalImageOcrEngine { _, _ ->
                ocrCalls++
                "فهرس المحتويات\nالفصل الأول"
            },
            pageRenderer = { _, _, _, _ -> Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) }
        )

        val toc = extractor.extractOutlineTocLocally(context, Uri.fromFile(pdfFile))

        assertTrue(toc.contains("فهرس المحتويات"))
        assertEquals(1, ocrCalls)
    }

    @Test
    fun `extractImageTextLocally handles detected text and empty image guidance`() = runTest {
        val imageFile = File(context.cacheDir, "sample_ocr.png").apply {
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            FileOutputStream(this).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
        }

        val withTextExtractor = LocalTextExtractor(
            imageOcrEngine = LocalImageOcrEngine { _, _ -> "هذا نص عربي — Offline English Text" }
        )
        val found = withTextExtractor.extractImageTextLocally(context, Uri.fromFile(imageFile))
        assertTrue(found.hasDetectedText)
        assertEquals("هذا نص عربي — Offline English Text", found.text)

        val emptyExtractor = LocalTextExtractor(
            imageOcrEngine = LocalImageOcrEngine { _, _ -> "" }
        )
        val missing = emptyExtractor.extractImageTextLocally(context, Uri.fromFile(imageFile))
        assertFalse(missing.hasDetectedText)
        assertTrue(missing.text.contains("لم يتم اكتشاف نص عربي أو إنجليزي"))
    }

    @Test
    fun `executeLocalQueue marks the in-flight batch failed so retry can find its pages`() = runTest {
        val pdfFile = createSamplePdf(includeOutline = false)
        val doc = LocalPdfDocument(
            uriString = Uri.fromFile(pdfFile).toString(),
            displayName = "offline_book_retry.pdf",
            sizeBytes = pdfFile.length(),
            pageCount = 3
        )
        val extractor = LocalTextExtractor(
            imageOcrEngine = LocalImageOcrEngine { _, _ ->
                throw java.io.IOException("Simulated local OCR failure")
            },
            pageRenderer = { _, _, _, _ -> Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) }
        )
        val runner = BookBatchRunner(
            pdfRepository = LocalPdfRepository(),
            extractionRepository = extractionRepo,
            localTextExtractor = extractor
        )

        extractionRepo.initializeOrResumeJob(doc, PdfAnalysisMode.EXTRACT_TEXT, batchSize = 2)
        try {
            runner.executeLocalQueue(
                context = context,
                document = doc,
                pageQueue = listOf(1, 2),
                chunkSize = 2,
                onProgress = {}
            )
            throw AssertionError("Expected the simulated OCR failure to escape the batch runner")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.cause is java.io.IOException)
            assertEquals("Simulated local OCR failure", expected.cause!!.message)
        }

        assertEquals(listOf(1, 2), extractionRepo.getFailedPageNumbers(doc.uriString))
        // Page 3 was not in the failed batch and must still be included in a resume operation.
        assertEquals(listOf(1, 2, 3), extractionRepo.getRemainingPageNumbers(doc.uriString))
        assertEquals(ExtractionJobStatus.FAILED.name, extractionRepo.getJob(doc.uriString)!!.status)
    }

    @Test
    fun `executeLocalQueue processes pages offline and persists completion in Room`() = runTest {
        val pdfFile = createSamplePdf(includeOutline = false)
        val doc = LocalPdfDocument(
            uriString = Uri.fromFile(pdfFile).toString(),
            displayName = "offline_book.pdf",
            sizeBytes = pdfFile.length(),
            pageCount = 2
        )
        val extractor = LocalTextExtractor(
            imageOcrEngine = LocalImageOcrEngine { _, _ -> "OCR Page Two Content" },
            pageRenderer = { _, _, _, _ -> Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) }
        )
        val runner = BookBatchRunner(
            pdfRepository = LocalPdfRepository(),
            extractionRepository = extractionRepo,
            localTextExtractor = extractor
        )

        extractionRepo.initializeOrResumeJob(doc, PdfAnalysisMode.EXTRACT_TEXT, batchSize = 5)
        runner.executeLocalQueue(
            context = context,
            document = doc,
            pageQueue = listOf(1, 2),
            chunkSize = 5,
            onProgress = {}
        )

        val job = extractionRepo.getJob(doc.uriString)!!
        assertEquals(ExtractionJobStatus.COMPLETED.name, job.status)
        assertEquals(2, job.completedPages)

        val pages = database.bookExtractionDao().getPages(doc.uriString)
        assertEquals(2, pages.size)
        assertEquals(ExtractedPageStatus.DONE.name, pages[0].status)
        assertTrue(pages[0].extractedText.contains("Hello Offline PDF Page One"))
        assertEquals("OCR Page Two Content", pages[1].extractedText)
    }

    private fun createSamplePdf(includeOutline: Boolean): File {
        val file = File(context.cacheDir, "sample_local_${System.nanoTime()}.pdf")
        PDDocument().use { doc ->
            val page1 = PDPage()
            val page2 = PDPage()
            doc.addPage(page1)
            doc.addPage(page2)

            PDPageContentStream(doc, page1).use { content ->
                content.beginText()
                content.setFont(PDType1Font.HELVETICA, 12f)
                content.newLineAtOffset(50f, 700f)
                content.showText("Hello Offline PDF Page One")
                content.endText()
            }

            if (includeOutline) {
                val outline = PDDocumentOutline()
                val item1 = PDOutlineItem().apply {
                    title = "Chapter 1: Introduction"
                    setDestination(page1)
                }
                val item2 = PDOutlineItem().apply {
                    title = "Chapter 2: Scanned Appendix"
                    setDestination(page2)
                }
                outline.addLast(item1)
                outline.addLast(item2)
                doc.documentCatalog.documentOutline = outline
            }

            doc.save(file)
        }
        return file
    }
}
