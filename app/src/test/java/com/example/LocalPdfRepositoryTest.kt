package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.pdf.LocalPdfDocument
import com.example.pdf.LocalPdfRepository
import com.example.pdf.PageRangeValidationResult
import com.example.pdf.PdfErrorReason
import com.example.pdf.PdfLoadResult
import com.example.pdf.PdfTooLargeException
import com.example.pdf.PickPdfDocumentContract
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalPdfRepositoryTest {

    private lateinit var context: Context
    private lateinit var repository: LocalPdfRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        repository = LocalPdfRepository()
        context.getSharedPreferences("local_pdf_library", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `formatFileSize formats bytes KB and MB accurately`() {
        assertEquals("غير معروف", LocalPdfRepository.formatFileSize(0L))
        assertEquals("512 B", LocalPdfRepository.formatFileSize(512L))
        assertEquals("2.0 KB", LocalPdfRepository.formatFileSize(2048L))
        assertEquals("1.50 MB", LocalPdfRepository.formatFileSize((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun `validatePageRange accepts valid ranges and rejects invalid inputs`() {
        val valid = LocalPdfRepository.validatePageRange("1", "5", 20)
        assertTrue(valid is PageRangeValidationResult.Valid)
        assertEquals(1, (valid as PageRangeValidationResult.Valid).startPage)
        assertEquals(5, valid.endPage)

        assertTrue(LocalPdfRepository.validatePageRange("0", "5", 20) is PageRangeValidationResult.Invalid)
        assertTrue(LocalPdfRepository.validatePageRange("6", "3", 20) is PageRangeValidationResult.Invalid)
        assertTrue(LocalPdfRepository.validatePageRange("1", "25", 20) is PageRangeValidationResult.Invalid)
        assertTrue(LocalPdfRepository.validatePageRange("1", "15", 20) is PageRangeValidationResult.Invalid)
        assertTrue(LocalPdfRepository.validatePageRange("abc", "5", 20) is PageRangeValidationResult.Invalid)
        assertTrue(LocalPdfRepository.validatePageRange("1", "1", 0) is PageRangeValidationResult.Invalid)
    }

    @Test
    fun `saveRecentPdf deduplicates and caps recent list at 5`() {
        for (i in 1..7) {
            repository.saveRecentPdf(
                context,
                LocalPdfDocument(
                    uriString = "content://docs/$i",
                    displayName = "Book $i.pdf",
                    sizeBytes = 1024L * i,
                    pageCount = i * 10
                )
            )
        }
        val recent = repository.getRecentPdfs(context)
        assertEquals(5, recent.size)
        assertEquals("Book 7.pdf", recent.first().displayName)

        // Re-saving an older item moves it to the top without duplicating
        repository.saveRecentPdf(
            context,
            LocalPdfDocument(
                uriString = "content://docs/5",
                displayName = "Book 5.pdf",
                sizeBytes = 5120L,
                pageCount = 50
            )
        )
        val updated = repository.getRecentPdfs(context)
        assertEquals(5, updated.size)
        assertEquals("Book 5.pdf", updated.first().displayName)

        val afterRemove = repository.removeRecentPdf(context, "content://docs/5")
        assertEquals(4, afterRemove.size)
        assertFalse(afterRemove.any { it.uriString == "content://docs/5" })
    }

    @Test
    fun `inspectPdfDocument rejects non-pdf files`() = runTest {
        val txtFile = File(context.cacheDir, "notes.txt").apply {
            writeText("Hello plain text")
        }
        val result = repository.inspectPdfDocument(context, Uri.fromFile(txtFile))
        assertTrue(result is PdfLoadResult.Error)
        assertEquals(PdfErrorReason.INVALID_MIME_TYPE, (result as PdfLoadResult.Error).reason)
    }

    @Test
    fun `inspectPdfDocument rejects empty pdf files`() = runTest {
        val emptyPdf = File(context.cacheDir, "empty.pdf").apply {
            writeBytes(byteArrayOf())
        }
        val result = repository.inspectPdfDocument(context, Uri.fromFile(emptyPdf))
        assertTrue(result is PdfLoadResult.Error)
        assertEquals(PdfErrorReason.EMPTY_OR_UNREADABLE, (result as PdfLoadResult.Error).reason)
    }

    @Test(expected = PdfTooLargeException::class)
    fun `readPdfBytesForInline throws PdfTooLargeException when file exceeds maxBytes`() = runTest {
        val largeFile = File(context.cacheDir, "large.pdf").apply {
            writeBytes(ByteArray(2048) { 0x25 })
        }
        repository.readPdfBytesForInline(context, Uri.fromFile(largeFile), maxBytes = 1024L)
    }

    @Test
    fun `readPdfBytesForInline reports progress up to 100 percent`() = runTest {
        val payload = ByteArray(16384) { 0x25 }
        val file = File(context.cacheDir, "progress.pdf").apply {
            writeBytes(payload)
        }
        val updates = mutableListOf<Float>()
        val result = repository.readPdfBytesForInline(
            context = context,
            uri = Uri.fromFile(file),
            maxBytes = 65536L,
            expectedSizeBytes = payload.size.toLong(),
            onProgress = { updates.add(it) }
        )
        assertEquals(payload.size, result.size)
        assertTrue(updates.isNotEmpty())
        assertEquals(1f, updates.last(), 0.001f)
    }

    @Test
    fun `PickPdfDocumentContract configures SAF OpenDocument intent properly`() {
        val contract = PickPdfDocumentContract()
        val intent = contract.createIntent(context, arrayOf("application/pdf"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0)
    }
}
