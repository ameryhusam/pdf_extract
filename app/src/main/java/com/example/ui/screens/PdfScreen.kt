package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.export.DocumentExporter
import com.example.export.ExportFileFormat
import com.example.pdf.ExtractionEngineMode
import com.example.pdf.LocalPdfRepository
import com.example.pdf.PdfAnalysisMode
import com.example.pdf.rememberPdfPickerLauncher
import com.example.viewmodel.BookAnalyzerViewModel
import com.example.viewmodel.UiState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfScreen(viewModel: BookAnalyzerViewModel) {
    val context = LocalContext.current
    val clipboardManager: ClipboardManager = LocalClipboardManager.current
    val uiState by viewModel.pdfUiState.collectAsStateWithLifecycle()
    val selectedPdf by viewModel.selectedPdf.collectAsStateWithLifecycle()
    val recentPdfs by viewModel.recentPdfs.collectAsStateWithLifecycle()
    val isInspectingPdf by viewModel.isInspectingPdf.collectAsStateWithLifecycle()
    val pdfPickerError by viewModel.pdfPickerError.collectAsStateWithLifecycle()
    val previewBitmap by viewModel.previewBitmap.collectAsStateWithLifecycle()
    val currentPreviewPage by viewModel.currentPreviewPage.collectAsStateWithLifecycle()
    val deviceBatchProfile by viewModel.deviceBatchProfile.collectAsStateWithLifecycle()
    val activeJob by viewModel.activeJob.collectAsStateWithLifecycle()
    val extractedPages by viewModel.extractedPages.collectAsStateWithLifecycle()
    val batchProgress by viewModel.batchProgress.collectAsStateWithLifecycle()
    val isBatchRunning by viewModel.isBatchRunning.collectAsStateWithLifecycle()
    val batchErrorMessage by viewModel.batchErrorMessage.collectAsStateWithLifecycle()
    val engineMode by viewModel.engineMode.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var usePageRange by rememberSaveable { mutableStateOf(false) }
    var startPage by rememberSaveable { mutableStateOf("1") }
    var endPage by rememberSaveable { mutableStateOf("5") }

    LaunchedEffect(Unit) {
        viewModel.loadRecentPdfs(context)
    }

    LaunchedEffect(selectedPdf?.uriString) {
        selectedPdf?.let { doc ->
            usePageRange = doc.requiresPageRangeForLocalProcessing
            startPage = "1"
            endPage = minOf(doc.pageCount, LocalPdfRepository.MAX_PAGES_PER_IMAGE_BATCH).toString()
        }
    }

    val pdfPickerLauncher = rememberPdfPickerLauncher { uri ->
        viewModel.onPdfPicked(context, uri)
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { destUri ->
        if (destUri != null) {
            viewModel.exportExtractedBook(context, destUri, asMarkdown = false) { result ->
                coroutineScope.launch {
                    val msg = result.fold(
                        onSuccess = { "تم تصدير الكتاب بنجاح ($it حرفاً)" },
                        onFailure = { it.localizedMessage ?: "فشل تصدير الملف" }
                    )
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    val exportMdLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { destUri ->
        if (destUri != null) {
            viewModel.exportExtractedBook(context, destUri, asMarkdown = true) { result ->
                coroutineScope.launch {
                    val msg = result.fold(
                        onSuccess = { "تم تصدير ملف Markdown بنجاح ($it حرفاً)" },
                        onFailure = { it.localizedMessage ?: "فشل تصدير الملف" }
                    )
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    val exportBookDocxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFileFormat.DOCX.mimeType)
    ) { destUri ->
        if (destUri != null) {
            viewModel.exportExtractedBook(context, destUri, ExportFileFormat.DOCX) { result ->
                coroutineScope.launch {
                    val msg = result.fold(
                        onSuccess = { "تم تصدير ملف Word بنجاح ($it حرفاً)" },
                        onFailure = { it.localizedMessage ?: "فشل تصدير ملف Word" }
                    )
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    val exportSinglePdfTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFileFormat.TXT.mimeType)
    ) { destUri ->
        val currentSuccess = uiState as? UiState.Success
        if (destUri != null && currentSuccess != null) {
            val docTitle = selectedPdf?.displayName ?: currentSuccess.title
            viewModel.exportTextResult(
                context = context,
                destUri = destUri,
                title = docTitle,
                content = currentSuccess.resultText,
                format = ExportFileFormat.TXT
            ) { result ->
                coroutineScope.launch {
                    val msg = result.fold(
                        onSuccess = { "تم حفظ الملف النصي بنجاح ($it حرفاً)" },
                        onFailure = { it.localizedMessage ?: "فشل حفظ الملف النصي" }
                    )
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    val exportSinglePdfDocxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFileFormat.DOCX.mimeType)
    ) { destUri ->
        val currentSuccess = uiState as? UiState.Success
        if (destUri != null && currentSuccess != null) {
            val docTitle = selectedPdf?.displayName ?: currentSuccess.title
            viewModel.exportTextResult(
                context = context,
                destUri = destUri,
                title = docTitle,
                content = currentSuccess.resultText,
                format = ExportFileFormat.DOCX
            ) { result ->
                coroutineScope.launch {
                    val msg = result.fold(
                        onSuccess = { "تم حفظ ملف Word بنجاح ($it حرفاً)" },
                        onFailure = { it.localizedMessage ?: "فشل حفظ ملف Word" }
                    )
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("تحليل الكتب وملفات الـ PDF") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Upload Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PictureAsPdf,
                            contentDescription = "أيقونة اختيار PDF",
                            modifier = Modifier.size(52.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (selectedPdf == null) {
                                "ارفع كتاباً أو مستنداً بصيغة PDF من ذاكرة الجهاز"
                            } else {
                                "تم تجهيز الكتاب للتحليل"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                            enabled = !isInspectingPdf && !isBatchRunning,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.testTag("pick_pdf_button")
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (selectedPdf == null) "اختر ملف PDF من الجهاز" else "اختيار ملف PDF آخر")
                        }
                    }
                }

                if (isInspectingPdf) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .testTag("pdf_inspecting_progress"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "جاري فحص ملف الـ PDF وتجهيز المعاينة...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                pdfPickerError?.let { errorMsg ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pdf_picker_error_card")
                    ) {
                        Text(
                            text = errorMsg,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                // Selected PDF Metadata & Preview + Full-Book Batch Card
                selectedPdf?.let { doc ->
                    PdfMetadataAndPreviewCard(
                        document = doc,
                        previewBitmap = previewBitmap,
                        currentPageIndex = currentPreviewPage,
                        onPrevPage = { viewModel.loadPreviewPage(context, currentPreviewPage - 1) },
                        onNextPage = { viewModel.loadPreviewPage(context, currentPreviewPage + 1) }
                    )

                    EngineModeSelectorCard(
                        selectedMode = engineMode,
                        enabled = !isBatchRunning && uiState !is UiState.Loading,
                        onSelectMode = { viewModel.setEngineMode(it) }
                    )

                    FullBookBatchCard(
                        document = doc,
                        deviceProfile = deviceBatchProfile,
                        activeJob = activeJob,
                        extractedPages = extractedPages,
                        batchProgress = batchProgress,
                        isBatchRunning = isBatchRunning,
                        batchErrorMessage = batchErrorMessage,
                        engineMode = engineMode,
                        onStartOrResume = {
                            viewModel.startOrResumeFullBookExtraction(context, PdfAnalysisMode.EXTRACT_TEXT, engineMode)
                        },
                        onPause = { viewModel.pauseFullBookExtraction() },
                        onRetryFailed = { viewModel.retryFailedPages(context, engineMode) },
                        onResetJob = { viewModel.resetFullBookJob(context) },
                        onCopyMerged = {
                            val merged = viewModel.buildMergedBookText(asMarkdown = false)
                            if (merged.isNotBlank()) {
                                clipboardManager.setText(AnnotatedString(merged))
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar("تم نسخ النص المجمّع للكتاب إلى الحافظة")
                                }
                            }
                        },
                        onExportTxt = {
                            val baseName = DocumentExporter.sanitizeFileName(doc.displayName, "book_extracted")
                            exportTxtLauncher.launch("$baseName.txt")
                        },
                        onExportMarkdown = {
                            val baseName = DocumentExporter.sanitizeFileName(doc.displayName, "book_extracted")
                            exportMdLauncher.launch("$baseName.md")
                        },
                        onExportDocx = {
                            val baseName = DocumentExporter.sanitizeFileName(doc.displayName, "book_extracted")
                            exportBookDocxLauncher.launch("$baseName.docx")
                        },
                        onShareTxt = {
                            viewModel.shareExtractedBook(context, ExportFileFormat.TXT) { err ->
                                coroutineScope.launch { snackbarHostState.showSnackbar(err) }
                            }
                        },
                        onShareDocx = {
                            viewModel.shareExtractedBook(context, ExportFileFormat.DOCX) { err ->
                                coroutineScope.launch { snackbarHostState.showSnackbar(err) }
                            }
                        }
                    )

                    HorizontalDivider()

                    Text(
                        text = "تحليل سريع لنطاق صفحات أو فهرس:",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )

                    PageRangeSelectorSection(
                        totalPages = doc.pageCount,
                        forcePageRange = doc.requiresPageRangeForLocalProcessing,
                        usePageRange = usePageRange,
                        onTogglePageRange = { usePageRange = it },
                        startPage = startPage,
                        onStartPageChange = { startPage = it },
                        endPage = endPage,
                        onEndPageChange = { endPage = it }
                    )

                    val isBusy = uiState is UiState.Loading || isBatchRunning
                    val isLocalMode = engineMode == ExtractionEngineMode.LOCAL_OFFLINE
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.analyzeSelectedPdf(
                                    context = context,
                                    mode = PdfAnalysisMode.TOC,
                                    usePageRange = usePageRange,
                                    startPageInput = startPage,
                                    endPageInput = endPage,
                                    engineMode = engineMode
                                )
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .weight(1.0f)
                                .testTag("analyze_toc_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (isLocalMode) "فهرس محلي" else "استخراج الفهرس")
                        }

                        Button(
                            onClick = {
                                viewModel.analyzeSelectedPdf(
                                    context = context,
                                    mode = PdfAnalysisMode.SUMMARIZE,
                                    usePageRange = usePageRange,
                                    startPageInput = startPage,
                                    endPageInput = endPage,
                                    engineMode = engineMode
                                )
                            },
                            enabled = !isBusy && !isLocalMode,
                            modifier = Modifier
                                .weight(1.0f)
                                .testTag("analyze_summary_button")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("التلخيص غير متاح في الوضع المحلي")
                        }
                    }

                    Button(
                        onClick = {
                            viewModel.analyzeSelectedPdf(
                                context = context,
                                mode = PdfAnalysisMode.EXTRACT_TEXT,
                                usePageRange = usePageRange,
                                startPageInput = startPage,
                                endPageInput = endPage,
                                engineMode = engineMode
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("analyze_text_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (isLocalMode) {
                                "استخراج النصوص محلياً (للنطاق)"
                            } else {
                                "استخراج النصوص وتنظيمها (للنطاق)"
                            }
                        )
                    }
                }

                // State Handling for Single-Shot Range/Inline Analysis
                when (val state = uiState) {
                    is UiState.Loading -> {
                        AnalysisProgressCard(
                            loadingState = state,
                            onCancel = { viewModel.cancelPdfAnalysis() },
                            testTagPrefix = "pdf"
                        )
                    }
                    is UiState.Error -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pdf_error_card")
                        ) {
                            Text(
                                text = state.message,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    is UiState.Success -> {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pdf_result_card"),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = state.title.ifBlank { "نتيجة التحليل" },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(AnnotatedString(state.resultText))
                                            coroutineScope.launch {
                                                snackbarHostState.showSnackbar("تم نسخ النص إلى الحافظة بنجاح")
                                            }
                                        },
                                        modifier = Modifier.testTag("copy_pdf_result_button")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "نسخ النص")
                                    }
                                }
                                HorizontalDivider()
                                Text(
                                    text = state.resultText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    lineHeight = 24.sp
                                )
                                HorizontalDivider()
                                val baseName = DocumentExporter.sanitizeFileName(
                                    selectedPdf?.displayName ?: state.title,
                                    "pdf_extracted"
                                )
                                val docTitle = selectedPdf?.displayName ?: state.title.ifBlank { "نتيجة التحليل" }
                                ExportAndShareActionRow(
                                    onSaveTxt = { exportSinglePdfTxtLauncher.launch("$baseName.txt") },
                                    onSaveDocx = { exportSinglePdfDocxLauncher.launch("$baseName.docx") },
                                    onShareTxt = {
                                        viewModel.shareTextResult(
                                            context = context,
                                            baseFileName = baseName,
                                            title = docTitle,
                                            content = state.resultText,
                                            format = ExportFileFormat.TXT,
                                            onError = { err -> coroutineScope.launch { snackbarHostState.showSnackbar(err) } }
                                        )
                                    },
                                    onShareDocx = {
                                        viewModel.shareTextResult(
                                            context = context,
                                            baseFileName = baseName,
                                            title = docTitle,
                                            content = state.resultText,
                                            format = ExportFileFormat.DOCX,
                                            onError = { err -> coroutineScope.launch { snackbarHostState.showSnackbar(err) } }
                                        )
                                    },
                                    testTagPrefix = "pdf_result"
                                )
                            }
                        }
                    }
                    is UiState.Idle -> Unit
                }

                // Recent PDFs Section
                RecentPdfsSection(
                    recentPdfs = recentPdfs,
                    selectedUri = selectedPdf?.uriString,
                    onSelectRecent = { doc -> viewModel.openRecentPdf(context, doc) },
                    onRemoveRecent = { uriString -> viewModel.removeRecentPdf(context, uriString) }
                )
            }
        }
    }
}
