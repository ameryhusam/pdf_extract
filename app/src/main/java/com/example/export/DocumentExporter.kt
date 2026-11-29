package com.example.export

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportFileFormat(
    val extension: String,
    val mimeType: String,
    val labelAr: String
) {
    TXT("txt", "text/plain", "ملف نصي (TXT)"),
    DOCX(
        "docx",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "ملف Word (DOCX)"
    ),
    MARKDOWN("md", "text/markdown", "ملف Markdown (MD)")
}

object DocumentExporter {

    private val ARABIC_REGEX = Regex("[\\u0600-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF]")
    private val PAGE_HEADER_REGEX = Regex("^(---|##)\\s*صفحة\\s+\\d+.*$")

    fun sanitizeFileName(raw: String, fallback: String = "extracted_text"): String {
        val cleaned = raw
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_")
            .trim()
            .trim('.', '_')
        return cleaned.ifBlank { fallback }
    }

    fun containsArabic(text: String): Boolean = ARABIC_REGEX.containsMatchIn(text)

    fun writeTxt(outputStream: OutputStream, content: String): Int {
        val bytes = content.toByteArray(Charsets.UTF_8)
        outputStream.write(bytes)
        outputStream.flush()
        return content.length
    }

    fun writeDocx(outputStream: OutputStream, title: String, content: String): Int {
        val cleanTitle = stripInvalidXmlChars(title.ifBlank { "النص المستخرج" })
        val cleanContent = stripInvalidXmlChars(content)
        val documentXml = buildWordDocumentXml(cleanTitle, cleanContent)

        ZipOutputStream(outputStream).use { zip ->
            putZipEntry(zip, "[Content_Types].xml", CONTENT_TYPES_XML)
            putZipEntry(zip, "_rels/.rels", ROOT_RELS_XML)
            putZipEntry(zip, "word/_rels/document.xml.rels", DOCUMENT_RELS_XML)
            putZipEntry(zip, "word/document.xml", documentXml)
        }
        return content.length
    }

    suspend fun exportTextToUri(
        context: Context,
        destUri: Uri,
        title: String,
        content: String,
        format: ExportFileFormat
    ): Int = withContext(Dispatchers.IO) {
        if (content.isBlank()) {
            throw IOException("لا يوجد نص مستخرج للتصدير بعد.")
        }
        context.contentResolver.openOutputStream(destUri)?.use { stream ->
            when (format) {
                ExportFileFormat.TXT, ExportFileFormat.MARKDOWN -> writeTxt(stream, content)
                ExportFileFormat.DOCX -> writeDocx(stream, title, content)
            }
        } ?: throw IOException("تعذر فتح ملف التصدير للكتابة.")
    }

    suspend fun createShareableFileUri(
        context: Context,
        baseFileName: String,
        title: String,
        content: String,
        format: ExportFileFormat
    ): Uri = withContext(Dispatchers.IO) {
        if (content.isBlank()) {
            throw IOException("لا يوجد نص مستخرج للمشاركة بعد.")
        }
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        // Clean stale cached export files older than 24 hours
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        exportDir.listFiles()?.forEach { oldFile ->
            if (oldFile.lastModified() < cutoff) {
                oldFile.delete()
            }
        }

        val safeName = sanitizeFileName(baseFileName)
        val outFile = File(exportDir, "${safeName}.${format.extension}")
        FileOutputStream(outFile).use { stream ->
            when (format) {
                ExportFileFormat.TXT, ExportFileFormat.MARKDOWN -> writeTxt(stream, content)
                ExportFileFormat.DOCX -> writeDocx(stream, title, content)
            }
        }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    }

    fun launchShareFileIntent(
        context: Context,
        fileUri: Uri,
        format: ExportFileFormat,
        chooserTitle: String = "مشاركة الملف المستخرج"
    ) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, fileUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    internal fun buildWordDocumentXml(title: String, content: String): String {
        val sb = StringBuilder()
        sb.append(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
"""
        )

        // Document title paragraph
        appendParagraphXml(
            sb = sb,
            text = title,
            isRtl = containsArabic(title),
            bold = true,
            fontSizeHalfPoints = 32,
            colorHex = "1B4D3E",
            spaceAfterTwips = 200
        )

        val lines = content.replace("\r\n", "\n").split("\n")
        for (rawLine in lines) {
            val line = rawLine.trimEnd()
            if (line.isBlank()) {
                appendParagraphXml(
                    sb = sb,
                    text = "",
                    isRtl = containsArabic(title),
                    bold = false,
                    fontSizeHalfPoints = 22,
                    colorHex = null,
                    spaceAfterTwips = 80
                )
            } else if (PAGE_HEADER_REGEX.matches(line.trim())) {
                val cleanHeader = line.trim().removePrefix("##").trim()
                appendParagraphXml(
                    sb = sb,
                    text = cleanHeader,
                    isRtl = true,
                    bold = true,
                    fontSizeHalfPoints = 26,
                    colorHex = "1B4D3E",
                    spaceAfterTwips = 120
                )
            } else {
                appendParagraphXml(
                    sb = sb,
                    text = line,
                    isRtl = containsArabic(line),
                    bold = false,
                    fontSizeHalfPoints = 22,
                    colorHex = null,
                    spaceAfterTwips = 100
                )
            }
        }

        sb.append(
            """    <w:sectPr>
      <w:pgSz w:w="11906" w:h="16838"/>
      <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
    </w:sectPr>
  </w:body>
</w:document>
"""
        )
        return sb.toString()
    }

    private fun appendParagraphXml(
        sb: StringBuilder,
        text: String,
        isRtl: Boolean,
        bold: Boolean,
        fontSizeHalfPoints: Int,
        colorHex: String?,
        spaceAfterTwips: Int
    ) {
        sb.append("    <w:p>\n      <w:pPr>\n")
        if (isRtl) {
            sb.append("        <w:bidi/>\n")
        }
        sb.append("        <w:spacing w:after=\"$spaceAfterTwips\"/>\n")
        sb.append("      </w:pPr>\n")

        if (text.isNotEmpty()) {
            sb.append("      <w:r>\n        <w:rPr>\n")
            if (isRtl) {
                sb.append("          <w:rtl/>\n")
            }
            if (bold) {
                sb.append("          <w:b/>\n")
            }
            if (colorHex != null) {
                sb.append("          <w:color w:val=\"$colorHex\"/>\n")
            }
            sb.append("          <w:sz w:val=\"$fontSizeHalfPoints\"/>\n")
            sb.append("          <w:szCs w:val=\"$fontSizeHalfPoints\"/>\n")
            sb.append("        </w:rPr>\n")
            sb.append("        <w:t xml:space=\"preserve\">")
            sb.append(escapeXml(text))
            sb.append("</w:t>\n      </w:r>\n")
        }
        sb.append("    </w:p>\n")
    }

    private fun putZipEntry(zip: ZipOutputStream, entryName: String, xmlContent: String) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(xmlContent.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun stripInvalidXmlChars(input: String): String {
        return buildString(input.length) {
            for (ch in input) {
                val code = ch.code
                if (code == 0x9 || code == 0xA || code == 0xD || code >= 0x20) {
                    append(ch)
                }
            }
        }
    }

    private fun escapeXml(input: String): String {
        return buildString(input.length) {
            for (ch in input) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(ch)
                }
            }
        }
    }

    private const val CONTENT_TYPES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>
"""

    private const val ROOT_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>
"""

    private const val DOCUMENT_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
</Relationships>
"""
}
