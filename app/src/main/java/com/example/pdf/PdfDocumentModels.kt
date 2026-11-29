package com.example.pdf

enum class PdfAnalysisMode(val labelAr: String) {
    TOC("فهرس المحتويات"),
    SUMMARIZE("ملخص الكتاب"),
    EXTRACT_TEXT("النصوص المستخرجة")
}

enum class ExtractionEngineMode(val labelAr: String, val shortLabelAr: String) {
    LOCAL_OFFLINE("استخراج محلي (بدون ذكاء اصطناعي)", "محلي")
}

data class LocalPdfDocument(
    val uriString: String,
    val displayName: String,
    val sizeBytes: Long,
    val pageCount: Int,
    val mimeType: String = "application/pdf",
    val lastOpenedAt: Long = System.currentTimeMillis()
) {
    val requiresPageRangeForLocalProcessing: Boolean
        get() = sizeBytes > LocalPdfRepository.MAX_LOCAL_PAGE_RANGE_BYTES
}

sealed interface PdfLoadResult {
    data class Success(val document: LocalPdfDocument) : PdfLoadResult
    data class Error(val message: String, val reason: PdfErrorReason) : PdfLoadResult
}

enum class PdfErrorReason {
    PERMISSION_DENIED,
    INVALID_MIME_TYPE,
    EMPTY_OR_UNREADABLE,
    PASSWORD_PROTECTED,
    CORRUPTED_PDF,
    UNKNOWN
}

sealed interface PageRangeValidationResult {
    data class Valid(val startPage: Int, val endPage: Int) : PageRangeValidationResult
    data class Invalid(val errorMessage: String) : PageRangeValidationResult
}
