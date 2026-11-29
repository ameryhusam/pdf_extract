package com.example.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BookExtractionDatabase
import com.example.data.local.BookExtractionJobEntity
import com.example.data.local.BookExtractionRepository
import com.example.data.local.ExtractedPageEntity
import com.example.data.local.ExtractionJobStatus
import com.example.export.DocumentExporter
import com.example.export.ExportFileFormat
import com.example.pdf.AdaptiveBatchSizer
import com.example.pdf.BatchProgressUpdate
import com.example.pdf.BookBatchRunner
import com.example.pdf.DeviceBatchProfile
import com.example.pdf.ExtractionEngineMode
import com.example.pdf.LocalPdfDocument
import com.example.pdf.LocalPdfRepository
import com.example.pdf.LocalTextExtractor
import com.example.pdf.PageRangeValidationResult
import com.example.pdf.PdfAnalysisMode
import com.example.pdf.PdfLoadResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "BookAnalyzerVM"

sealed interface UiState {
    data object Idle : UiState
    data class Loading(
        val progress: Float? = null,
        val statusMessage: String = "جاري التحليل...",
        val currentPage: Int? = null,
        val totalPages: Int? = null,
        val streamedPreview: String = ""
    ) : UiState
    data class Success(val resultText: String, val title: String = "") : UiState
    data class Error(val message: String) : UiState
}

sealed interface ChatState {
    data class Message(val role: String, val text: String)
}

class BookAnalyzerViewModel(
    private val pdfRepository: LocalPdfRepository = LocalPdfRepository(),
    private val injectedExtractionRepository: BookExtractionRepository? = null,
    private val localTextExtractor: LocalTextExtractor = LocalTextExtractor(pdfRepository = pdfRepository)
) : ViewModel() {

    private val _pdfUiState = MutableStateFlow<UiState>(UiState.Idle)
    val pdfUiState: StateFlow<UiState> = _pdfUiState.asStateFlow()

    private val _imageUiState = MutableStateFlow<UiState>(UiState.Idle)
    val imageUiState: StateFlow<UiState> = _imageUiState.asStateFlow()

    private val _selectedPdf = MutableStateFlow<LocalPdfDocument?>(null)
    val selectedPdf: StateFlow<LocalPdfDocument?> = _selectedPdf.asStateFlow()

    private val _recentPdfs = MutableStateFlow<List<LocalPdfDocument>>(emptyList())
    val recentPdfs: StateFlow<List<LocalPdfDocument>> = _recentPdfs.asStateFlow()

    private val _isInspectingPdf = MutableStateFlow(false)
    val isInspectingPdf: StateFlow<Boolean> = _isInspectingPdf.asStateFlow()

    private val _pdfPickerError = MutableStateFlow<String?>(null)
    val pdfPickerError: StateFlow<String?> = _pdfPickerError.asStateFlow()

    private val _previewBitmap = MutableStateFlow<Bitmap?>(null)
    val previewBitmap: StateFlow<Bitmap?> = _previewBitmap.asStateFlow()

    private val _currentPreviewPage = MutableStateFlow(0)
    val currentPreviewPage: StateFlow<Int> = _currentPreviewPage.asStateFlow()

    private val _deviceBatchProfile = MutableStateFlow<DeviceBatchProfile?>(null)
    val deviceBatchProfile: StateFlow<DeviceBatchProfile?> = _deviceBatchProfile.asStateFlow()

    private val _activeJob = MutableStateFlow<BookExtractionJobEntity?>(null)
    val activeJob: StateFlow<BookExtractionJobEntity?> = _activeJob.asStateFlow()

    private val _extractedPages = MutableStateFlow<List<ExtractedPageEntity>>(emptyList())
    val extractedPages: StateFlow<List<ExtractedPageEntity>> = _extractedPages.asStateFlow()

    private val _batchProgress = MutableStateFlow<BatchProgressUpdate?>(null)
    val batchProgress: StateFlow<BatchProgressUpdate?> = _batchProgress.asStateFlow()

    private val _batchErrorMessage = MutableStateFlow<String?>(null)
    val batchErrorMessage: StateFlow<String?> = _batchErrorMessage.asStateFlow()

    private val _isBatchRunning = MutableStateFlow(false)
    val isBatchRunning: StateFlow<Boolean> = _isBatchRunning.asStateFlow()

    private val _engineMode = MutableStateFlow(ExtractionEngineMode.LOCAL_OFFLINE)
    val engineMode: StateFlow<ExtractionEngineMode> = _engineMode.asStateFlow()

    fun setEngineMode(mode: ExtractionEngineMode) {
        if (!_isBatchRunning.value) {
            _engineMode.value = mode
        }
    }

    private val _chatMessages = MutableStateFlow<List<ChatState.Message>>(
        listOf(
            ChatState.Message("model", "أهلاً بك! اسألني عن أي كتاب أو اطلب مني تلخيص فصل أو استخراج الفهرس.")
        )
    )
    val chatMessages: StateFlow<List<ChatState.Message>> = _chatMessages.asStateFlow()

    private var pdfAnalysisJob: Job? = null
    private var fullBookBatchJob: Job? = null
    private var jobObserverJob: Job? = null
    private var pagesObserverJob: Job? = null
    private var imageAnalysisJob: Job? = null

    private fun getExtractionRepository(context: Context): BookExtractionRepository {
        return injectedExtractionRepository
            ?: BookExtractionRepository(BookExtractionDatabase.getInstance(context).bookExtractionDao())
    }

    fun loadRecentPdfs(context: Context) {
        if (_deviceBatchProfile.value == null) {
            _deviceBatchProfile.value = AdaptiveBatchSizer.detectDeviceProfile(context)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val recent = pdfRepository.getRecentPdfs(context)
            _recentPdfs.value = recent
        }
    }

    fun onPdfPicked(context: Context, uri: Uri) {
        pdfAnalysisJob?.cancel()
        fullBookBatchJob?.cancel()
        _isBatchRunning.value = false
        _batchProgress.value = null
        _batchErrorMessage.value = null

        if (_deviceBatchProfile.value == null) {
            _deviceBatchProfile.value = AdaptiveBatchSizer.detectDeviceProfile(context)
        }

        viewModelScope.launch {
            _isInspectingPdf.value = true
            _pdfPickerError.value = null
            _pdfUiState.value = UiState.Idle
            _previewBitmap.value = null
            _currentPreviewPage.value = 0

            when (val result = pdfRepository.inspectPdfDocument(context, uri)) {
                is PdfLoadResult.Success -> {
                    _selectedPdf.value = result.document
                    _recentPdfs.value = pdfRepository.getRecentPdfs(context)
                    observeRoomBookState(context, result.document.uriString)
                    _previewBitmap.value = pdfRepository.renderPdfPage(context, uri, 0)
                }
                is PdfLoadResult.Error -> {
                    _selectedPdf.value = null
                    _activeJob.value = null
                    _extractedPages.value = emptyList()
                    _pdfPickerError.value = result.message
                }
            }
            _isInspectingPdf.value = false
        }
    }

    private fun observeRoomBookState(context: Context, uriString: String) {
        val repo = getExtractionRepository(context)
        jobObserverJob?.cancel()
        pagesObserverJob?.cancel()

        jobObserverJob = viewModelScope.launch {
            // Normalize stale RUNNING status if the app process was restarted mid-job
            val existing = repo.getJob(uriString)
            if (existing != null && existing.status == ExtractionJobStatus.RUNNING.name && !_isBatchRunning.value) {
                repo.markJobStatus(uriString, ExtractionJobStatus.PAUSED, null)
            }
            repo.observeJob(uriString).collectLatest { job ->
                _activeJob.value = job
            }
        }
        pagesObserverJob = viewModelScope.launch {
            repo.observePages(uriString).collectLatest { pages ->
                _extractedPages.value = pages
            }
        }
    }

    fun openRecentPdf(context: Context, doc: LocalPdfDocument) {
        onPdfPicked(context, Uri.parse(doc.uriString))
    }

    fun removeRecentPdf(context: Context, uriString: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _recentPdfs.value = pdfRepository.removeRecentPdf(context, uriString)
            if (_selectedPdf.value?.uriString == uriString) {
                pdfAnalysisJob?.cancel()
                fullBookBatchJob?.cancel()
                _isBatchRunning.value = false
                _selectedPdf.value = null
                _activeJob.value = null
                _extractedPages.value = emptyList()
                _previewBitmap.value = null
                _pdfUiState.value = UiState.Idle
            }
        }
    }

    fun loadPreviewPage(context: Context, pageIndex: Int) {
        val doc = _selectedPdf.value ?: return
        if (pageIndex < 0 || pageIndex >= doc.pageCount) return
        viewModelScope.launch {
            _currentPreviewPage.value = pageIndex
            _previewBitmap.value = pdfRepository.renderPdfPage(context, Uri.parse(doc.uriString), pageIndex)
        }
    }

    fun startOrResumeFullBookExtraction(
        context: Context,
        mode: PdfAnalysisMode = PdfAnalysisMode.EXTRACT_TEXT,
        engineMode: ExtractionEngineMode = ExtractionEngineMode.LOCAL_OFFLINE
    ) {
        val doc = _selectedPdf.value ?: run {
            _batchErrorMessage.value = "يرجى اختيار ملف PDF أولاً."
            return
        }
        if (_isBatchRunning.value) return

        _engineMode.value = ExtractionEngineMode.LOCAL_OFFLINE
        val extractionRepo = getExtractionRepository(context)
        val runner = BookBatchRunner(
            pdfRepository = pdfRepository,
            extractionRepository = extractionRepo,
            localTextExtractor = localTextExtractor
        )
        val jobBatchSize = 5

        _batchErrorMessage.value = null
        fullBookBatchJob?.cancel()
        fullBookBatchJob = viewModelScope.launch {
            _isBatchRunning.value = true
            try {
                extractionRepo.initializeOrResumeJob(
                    document = doc,
                    mode = mode,
                    batchSize = jobBatchSize
                )
                val remainingPages = extractionRepo.getRemainingPageNumbers(doc.uriString)
                if (remainingPages.isEmpty()) {
                    extractionRepo.markJobStatus(doc.uriString, ExtractionJobStatus.COMPLETED, null)
                } else {
                    runner.executeLocalQueue(
                        context = context,
                        document = doc,
                        pageQueue = remainingPages,
                        chunkSize = jobBatchSize,
                        onProgress = { progressUpdate -> _batchProgress.value = progressUpdate }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Local full-book extraction failed", e)
                _batchErrorMessage.value = e.localizedMessage ?: "حدث خطأ أثناء الاستخراج المحلي."
            } finally {
                _isBatchRunning.value = false
            }
        }
    }

    fun pauseFullBookExtraction() {
        fullBookBatchJob?.cancel()
        fullBookBatchJob = null
        _isBatchRunning.value = false
    }

    fun retryFailedPages(
        context: Context,
        engineMode: ExtractionEngineMode = ExtractionEngineMode.LOCAL_OFFLINE
    ) {
        val doc = _selectedPdf.value ?: return
        if (_activeJob.value == null || _isBatchRunning.value) return

        _engineMode.value = ExtractionEngineMode.LOCAL_OFFLINE
        val extractionRepo = getExtractionRepository(context)
        val runner = BookBatchRunner(
            pdfRepository = pdfRepository,
            extractionRepository = extractionRepo,
            localTextExtractor = localTextExtractor
        )

        _batchErrorMessage.value = null
        fullBookBatchJob?.cancel()
        fullBookBatchJob = viewModelScope.launch {
            _isBatchRunning.value = true
            try {
                val failedPages = extractionRepo.getFailedPageNumbers(doc.uriString)
                if (failedPages.isNotEmpty()) {
                    extractionRepo.markJobStatus(doc.uriString, ExtractionJobStatus.RUNNING, null)
                    runner.executeLocalQueue(
                        context = context,
                        document = doc,
                        pageQueue = failedPages,
                        chunkSize = 5,
                        onProgress = { progressUpdate -> _batchProgress.value = progressUpdate }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Retry failed local pages error", e)
                _batchErrorMessage.value = e.localizedMessage ?: "فشلت إعادة محاولة الصفحات محلياً."
            } finally {
                _isBatchRunning.value = false
            }
        }
    }

    fun resetFullBookJob(context: Context) {
        val doc = _selectedPdf.value ?: return
        fullBookBatchJob?.cancel()
        fullBookBatchJob = null
        _isBatchRunning.value = false
        _batchProgress.value = null
        _batchErrorMessage.value = null
        viewModelScope.launch(Dispatchers.IO) {
            getExtractionRepository(context).resetJob(doc.uriString)
        }
    }

    fun exportExtractedBook(
        context: Context,
        destUri: Uri,
        asMarkdown: Boolean,
        onResult: (Result<Int>) -> Unit
    ) {
        exportExtractedBook(
            context = context,
            destUri = destUri,
            format = if (asMarkdown) ExportFileFormat.MARKDOWN else ExportFileFormat.TXT,
            onResult = onResult
        )
    }

    fun exportExtractedBook(
        context: Context,
        destUri: Uri,
        format: ExportFileFormat,
        onResult: (Result<Int>) -> Unit
    ) {
        val doc = _selectedPdf.value ?: run {
            onResult(Result.failure(IllegalStateException("لا يوجد كتاب محدد.")))
            return
        }
        viewModelScope.launch {
            try {
                val charsWritten = getExtractionRepository(context).exportToUri(
                    context = context,
                    jobUri = doc.uriString,
                    destUri = destUri,
                    format = format
                )
                onResult(Result.success(charsWritten))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Export failed", e)
                onResult(Result.failure(e))
            }
        }
    }

    fun shareExtractedBook(
        context: Context,
        format: ExportFileFormat,
        onError: (String) -> Unit
    ) {
        val doc = _selectedPdf.value ?: run {
            onError("لا يوجد كتاب محدد.")
            return
        }
        viewModelScope.launch {
            try {
                val shareUri = getExtractionRepository(context).prepareShareBookFile(
                    context = context,
                    jobUri = doc.uriString,
                    format = format
                )
                DocumentExporter.launchShareFileIntent(context, shareUri, format)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Share failed", e)
                onError(e.localizedMessage ?: "تعذر مشاركة الملف.")
            }
        }
    }

    fun exportTextResult(
        context: Context,
        destUri: Uri,
        title: String,
        content: String,
        format: ExportFileFormat,
        onResult: (Result<Int>) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val charsWritten = DocumentExporter.exportTextToUri(
                    context = context,
                    destUri = destUri,
                    title = title,
                    content = content,
                    format = format
                )
                onResult(Result.success(charsWritten))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Text result export failed", e)
                onResult(Result.failure(e))
            }
        }
    }

    fun shareTextResult(
        context: Context,
        baseFileName: String,
        title: String,
        content: String,
        format: ExportFileFormat,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val shareUri = DocumentExporter.createShareableFileUri(
                    context = context,
                    baseFileName = baseFileName,
                    title = title,
                    content = content,
                    format = format
                )
                DocumentExporter.launchShareFileIntent(context, shareUri, format)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Text result share failed", e)
                onError(e.localizedMessage ?: "تعذر مشاركة الملف.")
            }
        }
    }

    fun buildMergedBookText(asMarkdown: Boolean): String {
        val job = _activeJob.value ?: return ""
        val pages = _extractedPages.value
        return BookExtractionRepository.buildMergedBookText(job, pages, asMarkdown)
    }

    fun clearPdfError() {
        _pdfPickerError.value = null
    }

    fun resetPdfState() {
        _pdfUiState.value = UiState.Idle
    }

    fun resetImageState() {
        _imageUiState.value = UiState.Idle
    }

    fun cancelPdfAnalysis() {
        pdfAnalysisJob?.cancel()
        pdfAnalysisJob = null
        _pdfUiState.value = UiState.Idle
    }

    fun cancelImageAnalysis() {
        imageAnalysisJob?.cancel()
        imageAnalysisJob = null
        _imageUiState.value = UiState.Idle
    }

    fun analyzeSelectedPdf(
        context: Context,
        mode: PdfAnalysisMode,
        usePageRange: Boolean,
        startPageInput: String,
        endPageInput: String,
        engineMode: ExtractionEngineMode = ExtractionEngineMode.LOCAL_OFFLINE
    ) {
        _engineMode.value = ExtractionEngineMode.LOCAL_OFFLINE
        val doc = _selectedPdf.value
        if (doc == null) {
            _pdfUiState.value = UiState.Error("يرجى اختيار ملف PDF من الجهاز أولاً.")
            return
        }
        analyzeSelectedPdfLocally(
            context = context,
            doc = doc,
            mode = mode,
            usePageRange = usePageRange,
            startPageInput = startPageInput,
            endPageInput = endPageInput
        )
    }

    private fun analyzeSelectedPdfLocally(
        context: Context,
        doc: LocalPdfDocument,
        mode: PdfAnalysisMode,
        usePageRange: Boolean,
        startPageInput: String,
        endPageInput: String
    ) {
        if (mode == PdfAnalysisMode.SUMMARIZE) {
            _pdfUiState.value = UiState.Error(
                "التلخيص الذكي يتطلب تفعيل وضع «الذكاء الاصطناعي»، بينما الوضع المحلي مخصص لاستخراج النصوص والفهارس على الجهاز."
            )
            return
        }

        pdfAnalysisJob?.cancel()
        pdfAnalysisJob = viewModelScope.launch {
            _pdfUiState.value = UiState.Loading(
                progress = 0.10f,
                statusMessage = "جاري المعالجة المحلية بدون إنترنت..."
            )
            try {
                val uri = Uri.parse(doc.uriString)
                if (mode == PdfAnalysisMode.TOC) {
                    val toc = localTextExtractor.extractOutlineTocLocally(context, uri)
                    _pdfUiState.value = UiState.Success(toc, "فهرس المحتويات (استخراج محلي)")
                    return@launch
                }

                val pagesToExtract = if (usePageRange) {
                    when (val validation = LocalPdfRepository.validatePageRange(startPageInput, endPageInput, doc.pageCount)) {
                        is PageRangeValidationResult.Invalid -> {
                            _pdfUiState.value = UiState.Error(validation.errorMessage)
                            return@launch
                        }
                        is PageRangeValidationResult.Valid -> (validation.startPage..validation.endPage).toList()
                    }
                } else {
                    (1..minOf(doc.pageCount, 30)).toList()
                }

                val extracted = localTextExtractor.extractPagesLocally(
                    context = context,
                    uri = uri,
                    pageNumbers = pagesToExtract,
                    onPageProcessed = { current, total, pageNum ->
                        val fraction = (current.toFloat() / total.coerceAtLeast(1).toFloat()).coerceIn(0.05f, 0.98f)
                        _pdfUiState.value = UiState.Loading(
                            progress = fraction,
                            statusMessage = "جاري استخراج الصفحة $pageNum محلياً...",
                            currentPage = current,
                            totalPages = total
                        )
                    }
                )
                val formatted = LocalTextExtractor.formatLocalRangeSummary(extracted)
                if (formatted.isNotBlank()) {
                    val title = if (!usePageRange && doc.pageCount > 30) {
                        "النصوص المستخرجة محلياً (أول 30 صفحة — استخدم المعالجة المتسلسلة للكتاب كاملاً)"
                    } else {
                        "النصوص المستخرجة محلياً (بدون ذكاء اصطناعي)"
                    }
                    _pdfUiState.value = UiState.Success(formatted, title)
                } else {
                    _pdfUiState.value = UiState.Error("تعذر استخراج نصوص من هذا النطاق محلياً.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Local PDF extraction failed", e)
                _pdfUiState.value = UiState.Error(e.localizedMessage ?: "حدث خطأ أثناء الاستخراج المحلي للـ PDF.")
            }
        }
    }

    fun analyzeImageLocally(context: Context, uri: Uri) {
        imageAnalysisJob?.cancel()
        imageAnalysisJob = viewModelScope.launch {
            _imageUiState.value = UiState.Loading(
                progress = 0.25f,
                statusMessage = "جاري قراءة الصورة واستخراج النص محلياً..."
            )
            try {
                val result = localTextExtractor.extractImageTextLocally(context, uri)
                _imageUiState.value = UiState.Success(
                    resultText = result.text,
                    title = if (result.hasDetectedText) {
                        "النص المستخرج محلياً (بدون ذكاء اصطناعي)"
                    } else {
                        "نتيجة الفحص المحلي"
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Local image OCR failed", e)
                _imageUiState.value = UiState.Error(e.localizedMessage ?: "تعذر قراءة الصورة محلياً.")
            }
        }
    }

    fun analyzeImage(context: Context, uri: Uri, taskType: String) {
        if (taskType == "OCR_DIACRITICS") {
            analyzeImageLocally(context, uri)
        } else {
            _imageUiState.value = UiState.Error(
                "الشرح والترجمة غير متاحين في الوضع المحلي حالياً. يمكن استخدام استخراج النص من الصورة محلياً."
            )
        }
    }

    fun sendChatMessage(messageText: String) {
        if (messageText.isBlank()) return
        val currentList = _chatMessages.value.toMutableList()
        currentList.add(ChatState.Message("user", messageText))
        currentList.add(
            ChatState.Message(
                "model",
                "المساعد الذكي متوقف مؤقتاً في الإصدار المحلي. يمكنك حالياً استخراج النصوص من ملفات PDF والصور وحفظ النتائج على الجهاز."
            )
        )
        _chatMessages.value = currentList
    }
}
}
                val reply = response.text ?: "عذراً، لم أتمكن من الرد."
                currentList.add(ChatState.Message("model", reply))
                _chatMessages.value = currentList.toList()
            } catch (e: Exception) {
                Log.e(TAG, "Chat error", e)
                currentList.add(ChatState.Message("model", "عذراً، حدث خطأ في الاتصال بالذكاء الاصطناعي."))
                _chatMessages.value = currentList.toList()
            }
        }
    }
}
