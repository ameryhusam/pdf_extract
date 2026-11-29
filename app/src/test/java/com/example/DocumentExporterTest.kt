package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.export.DocumentExporter
import com.example.export.ExportFileFormat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DocumentExporterTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `sanitizeFileName strips pdf suffix and unsafe path characters`() {
        assertEquals("كتاب_التاريخ", DocumentExporter.sanitizeFileName("كتاب/التاريخ.pdf"))
        assertEquals("report_2026", DocumentExporter.sanitizeFileName("report:2026*.PDF"))
        assertEquals("fallback_name", DocumentExporter.sanitizeFileName("   ", "fallback_name"))
    }

    @Test
    fun `writeDocx generates valid OpenXML zip with RTL Arabic diacritics and escaped XML`() {
        val baos = ByteArrayOutputStream()
        val content = """
            --- صفحة 1 ---
            بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ
            English & Symbols <tag> "quoted" 'single'
        """.trimIndent()

        DocumentExporter.writeDocx(baos, "كتاب_العربية.pdf", content)

        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes()
                entry = zip.nextEntry
            }
        }

        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertTrue(entries.containsKey("word/_rels/document.xml.rels"))
        assertTrue(entries.containsKey("word/document.xml"))

        val documentXmlBytes = entries.getValue("word/document.xml")
        val documentXml = documentXmlBytes.toString(Charsets.UTF_8)

        // Verify valid XML parsing via DocumentBuilder
        val builder = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder()
        val parsedDoc = builder.parse(ByteArrayInputStream(documentXmlBytes))
        assertEquals("document", parsedDoc.documentElement.localName)

        assertTrue(documentXml.contains("<w:bidi/>"))
        assertTrue(documentXml.contains("<w:rtl/>"))
        assertTrue(documentXml.contains("بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ"))
        assertTrue(documentXml.contains("English &amp; Symbols &lt;tag&gt; &quot;quoted&quot; &apos;single&apos;"))
    }

    @Test
    fun `exportTextToUri saves TXT and DOCX files cleanly`() = runTest {
        val txtFile = File(context.cacheDir, "saved_result.txt")
        val docxFile = File(context.cacheDir, "saved_result.docx")
        val sample = "محتوى عربي مستخرج\n--- صفحة 1 ---\nSample text"

        val txtLen = DocumentExporter.exportTextToUri(
            context = context,
            destUri = Uri.fromFile(txtFile),
            title = "اختبار",
            content = sample,
            format = ExportFileFormat.TXT
        )
        assertEquals(sample.length, txtLen)
        assertEquals(sample, txtFile.readText(Charsets.UTF_8))

        val docxLen = DocumentExporter.exportTextToUri(
            context = context,
            destUri = Uri.fromFile(docxFile),
            title = "اختبار Word",
            content = sample,
            format = ExportFileFormat.DOCX
        )
        assertEquals(sample.length, docxLen)
        assertTrue(docxFile.length() > 0L)
        ZipInputStream(docxFile.inputStream()).use { zip ->
            val names = generateSequence { zip.nextEntry }.map { it.name }.toList()
            assertTrue("word/document.xml" in names)
        }
    }

    @Test
    fun `createShareableFileUri writes to exports cache and returns FileProvider content Uri`() = runTest {
        val uri = DocumentExporter.createShareableFileUri(
            context = context,
            baseFileName = "مذكرة/مهمة.pdf",
            title = "مذكرة مهمة",
            content = "نص جاهز للمشاركة",
            format = ExportFileFormat.DOCX
        )

        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.fileprovider", uri.authority)
        assertTrue(uri.toString().endsWith("مذكرة_مهمة.docx") || uri.path!!.contains("exports"))
    }
}
