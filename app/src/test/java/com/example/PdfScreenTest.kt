package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.local.BookExtractionJobEntity
import com.example.data.local.ExtractedPageEntity
import com.example.data.local.ExtractedPageStatus
import com.example.data.local.ExtractionJobStatus
import com.example.pdf.BatchProgressUpdate
import com.example.pdf.DeviceBatchProfile
import com.example.pdf.ExtractionEngineMode
import com.example.pdf.LocalPdfDocument
import com.example.pdf.LocalPdfRepository
import com.example.pdf.PdfAnalysisMode
import com.example.ui.screens.AnalysisProgressCard
import com.example.ui.screens.EngineModeSelectorCard
import com.example.ui.screens.ExportAndShareActionRow
import com.example.ui.screens.FullBookBatchCard
import com.example.ui.screens.PageRangeSelectorSection
import com.example.ui.screens.PdfMetadataAndPreviewCard
import com.example.ui.screens.PdfScreen
import com.example.viewmodel.BookAnalyzerViewModel
import com.example.viewmodel.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `PdfScreen shows upload button on initial state`() {
        val viewModel = BookAnalyzerViewModel()
        composeTestRule.setContent {
            MaterialTheme {
                PdfScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pick_pdf_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("اختر ملف PDF من الجهاز").assertIsDisplayed()
    }

    @Test
    fun `PdfMetadataAndPreviewCard displays document name and size`() {
        val doc = LocalPdfDocument(
            uriString = "content://docs/sample",
            displayName = "كتاب_البيان.pdf",
            sizeBytes = 2L * 1024L * 1024L,
            pageCount = 120
        )
        composeTestRule.setContent {
            MaterialTheme {
                PdfMetadataAndPreviewCard(
                    document = doc,
                    previewBitmap = null,
                    currentPageIndex = 0,
                    onPrevPage = {},
                    onNextPage = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pdf_file_name").assertIsDisplayed()
        composeTestRule.onNodeWithText("كتاب_البيان.pdf").assertIsDisplayed()
        composeTestRule.onNodeWithText("120 صفحة • 2.00 MB").assertIsDisplayed()
    }

    @Test
    fun `PageRangeSelectorSection forces page inputs when file is large`() {
        composeTestRule.setContent {
            MaterialTheme {
                PageRangeSelectorSection(
                    totalPages = 200,
                    forcePageRange = true,
                    usePageRange = true,
                    onTogglePageRange = {},
                    startPage = "1",
                    onStartPageChange = {},
                    endPage = "10",
                    onEndPageChange = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("start_page_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("end_page_input").assertIsDisplayed()
    }

    @Test
    fun `oversized PDF triggers requiresPageRangeForLocalProcessing flag`() {
        val largeDoc = LocalPdfDocument(
            uriString = "content://docs/huge",
            displayName = "موسوعة_كبيرة.pdf",
            sizeBytes = LocalPdfRepository.MAX_LOCAL_PAGE_RANGE_BYTES + 1024L,
            pageCount = 500
        )
        assert(largeDoc.requiresPageRangeForLocalProcessing)
    }

    @Test
    fun `AnalysisProgressCard renders determinate progress bar percentage pages and cancel`() {
        var cancelled = false
        composeTestRule.setContent {
            MaterialTheme {
                AnalysisProgressCard(
                    loadingState = UiState.Loading(
                        progress = 0.45f,
                        statusMessage = "جاري تجهيز الصفحة 4 من 10...",
                        currentPage = 4,
                        totalPages = 10,
                        streamedPreview = "الفصل الأول: مقدمة في علم النحو"
                    ),
                    onCancel = { cancelled = true },
                    testTagPrefix = "pdf"
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pdf_progress_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("pdf_progress_percentage").assertIsDisplayed()
        composeTestRule.onNodeWithText("45%").assertIsDisplayed()
        composeTestRule.onNodeWithText("الصفحة 4 من 10").assertIsDisplayed()
        composeTestRule.onNodeWithTag("pdf_streamed_preview").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cancel_pdf_analysis_button").performClick()
        assertTrue(cancelled)
    }

    @Test
    fun `AnalysisProgressCard renders indeterminate progress bar when progress is null`() {
        composeTestRule.setContent {
            MaterialTheme {
                AnalysisProgressCard(
                    loadingState = UiState.Loading(
                        progress = null,
                        statusMessage = "جاري المعالجة..."
                    ),
                    onCancel = {},
                    testTagPrefix = "image"
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("image_progress_bar").assertIsDisplayed()
        composeTestRule.onNodeWithText("جاري المعالجة...").assertIsDisplayed()
    }

    @Test
    fun `FullBookBatchCard shows start button in idle state and triggers callback`() {
        var started = false
        val doc = LocalPdfDocument("content://docs/book", "مقدمة_ابن_خلدون.pdf", 80L * 1024L * 1024L, 350)
        val profile = DeviceBatchProfile(3, 1280, 85, "وضع متوازن (3 صفحات/دفعة)")

        composeTestRule.setContent {
            MaterialTheme {
                FullBookBatchCard(
                    document = doc,
                    deviceProfile = profile,
                    activeJob = null,
                    extractedPages = emptyList(),
                    batchProgress = null,
                    isBatchRunning = false,
                    batchErrorMessage = null,
                    onStartOrResume = { started = true },
                    onPause = {},
                    onRetryFailed = {},
                    onResetJob = {},
                    onCopyMerged = {},
                    onExportTxt = {},
                    onExportMarkdown = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("full_book_batch_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("وضع متوازن (3 صفحات/دفعة)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("start_resume_full_book_button").performClick()
        assertTrue(started)
    }

    @Test
    fun `FullBookBatchCard shows progress bar counter and pause button while running`() {
        var paused = false
        val doc = LocalPdfDocument("content://docs/book", "كتاب.pdf", 60L * 1024L * 1024L, 100)
        val job = BookExtractionJobEntity(
            uriString = doc.uriString,
            displayName = doc.displayName,
            sizeBytes = doc.sizeBytes,
            totalPages = 100,
            modeName = PdfAnalysisMode.EXTRACT_TEXT.name,
            batchSize = 4,
            status = ExtractionJobStatus.RUNNING.name,
            completedPages = 25,
            failedPages = 0
        )

        composeTestRule.setContent {
            MaterialTheme {
                FullBookBatchCard(
                    document = doc,
                    deviceProfile = null,
                    activeJob = job,
                    extractedPages = emptyList(),
                    batchProgress = BatchProgressUpdate(
                        currentBatchPages = listOf(26, 27, 28, 29),
                        statusMessage = "جاري استخراج النص بدقة للصفحات (26–29)...",
                        completedPages = 25,
                        totalPages = 100,
                        failedPages = 0,
                        deviceProfileLabel = "وضع عالي الدقة (4 صفحات/دفعة)"
                    ),
                    isBatchRunning = true,
                    batchErrorMessage = null,
                    onStartOrResume = {},
                    onPause = { paused = true },
                    onRetryFailed = {},
                    onResetJob = {},
                    onCopyMerged = {},
                    onExportTxt = {},
                    onExportMarkdown = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("full_book_progress_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("full_book_saved_counter").assertIsDisplayed()
        composeTestRule.onNodeWithText("تم حفظ 25 من 100 صفحة").assertIsDisplayed()
        composeTestRule.onNodeWithText("25%").assertIsDisplayed()
        composeTestRule.onNodeWithTag("pause_full_book_button").performClick()
        assertTrue(paused)
    }

    @Test
    fun `FullBookBatchCard shows resume retry export and merged preview when paused with failed pages`() {
        var retried = false
        val doc = LocalPdfDocument("content://docs/book", "البيان.pdf", 40L * 1024L * 1024L, 10)
        val job = BookExtractionJobEntity(
            uriString = doc.uriString,
            displayName = doc.displayName,
            sizeBytes = doc.sizeBytes,
            totalPages = 10,
            modeName = PdfAnalysisMode.EXTRACT_TEXT.name,
            batchSize = 3,
            status = ExtractionJobStatus.PAUSED.name,
            completedPages = 4,
            failedPages = 2
        )
        val pages = listOf(
            ExtractedPageEntity(doc.uriString, 1, ExtractedPageStatus.DONE.name, "النص المستخرج للصفحة الأولى")
        )

        composeTestRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    FullBookBatchCard(
                        document = doc,
                        deviceProfile = null,
                        activeJob = job,
                        extractedPages = pages,
                        batchProgress = null,
                        isBatchRunning = false,
                        batchErrorMessage = null,
                        onStartOrResume = {},
                        onPause = {},
                        onRetryFailed = { retried = true },
                        onResetJob = {},
                        onCopyMerged = {},
                        onExportTxt = {},
                        onExportMarkdown = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("start_resume_full_book_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("استئناف الاستخراج").assertIsDisplayed()
        composeTestRule.onNodeWithTag("retry_failed_pages_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("export_txt_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("export_md_button").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("toggle_merged_preview_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("merged_book_preview").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("retry_failed_pages_button").performScrollTo().performClick()
        assertTrue(retried)
    }

    @Test
    fun `EngineModeSelectorCard shows the local-only mode and does not offer cloud AI`() {
        composeTestRule.setContent {
            MaterialTheme {
                EngineModeSelectorCard(
                    selectedMode = ExtractionEngineMode.LOCAL_OFFLINE,
                    enabled = true,
                    onSelectMode = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("engine_mode_selector_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("وضع التشغيل المحلي").assertIsDisplayed()
        composeTestRule.onNodeWithText("المعالجة تتم على الجهاز دون Firebase أو اتصال بخدمة ذكاء اصطناعي. يدعم استخراج النص من PDF الرقمي، وOCR العربي والإنجليزي للصور وصفحات PDF المصوّرة، واستخراج الإشارات المرجعية.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("engine_mode_ai_chip").assertDoesNotExist()
    }

    @Test
    fun `FullBookBatchCard displays local offline labels when LOCAL_OFFLINE engine is active`() {
        val doc = LocalPdfDocument("content://docs/local", "كتاب_رقمي.pdf", 12L * 1024L * 1024L, 50)
        composeTestRule.setContent {
            MaterialTheme {
                FullBookBatchCard(
                    document = doc,
                    deviceProfile = null,
                    activeJob = null,
                    extractedPages = emptyList(),
                    batchProgress = null,
                    isBatchRunning = false,
                    batchErrorMessage = null,
                    onStartOrResume = {},
                    onPause = {},
                    onRetryFailed = {},
                    onResetJob = {},
                    onCopyMerged = {},
                    onExportTxt = {},
                    onExportMarkdown = {},
                    engineMode = ExtractionEngineMode.LOCAL_OFFLINE
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("استخراج الكتاب كاملاً محلياً (بدون إنترنت)").assertIsDisplayed()
        composeTestRule.onNodeWithText("بدء الاستخراج المحلي للكتاب").assertIsDisplayed()
    }

    @Test
    fun `ExportAndShareActionRow triggers save and share callbacks for TXT and Word`() {
        var savedTxt = false
        var savedDocx = false
        var sharedTxt = false
        var sharedDocx = false

        composeTestRule.setContent {
            MaterialTheme {
                ExportAndShareActionRow(
                    onSaveTxt = { savedTxt = true },
                    onSaveDocx = { savedDocx = true },
                    onShareTxt = { sharedTxt = true },
                    onShareDocx = { sharedDocx = true },
                    testTagPrefix = "test_result"
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("test_result_save_txt_button").performClick()
        composeTestRule.onNodeWithTag("test_result_save_docx_button").performClick()
        composeTestRule.onNodeWithTag("test_result_share_txt_button").performClick()
        composeTestRule.onNodeWithTag("test_result_share_docx_button").performClick()

        assertTrue(savedTxt)
        assertTrue(savedDocx)
        assertTrue(sharedTxt)
        assertTrue(sharedDocx)
    }
}
