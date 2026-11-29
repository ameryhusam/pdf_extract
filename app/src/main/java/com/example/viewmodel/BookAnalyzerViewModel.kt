package com.example.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.example.pdf.PdfTooLargeException
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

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

    private val model by lazy {
        Firebase.ai.generativeModel("gemini-3.8-flash")
    }

    private val structuredBatchModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = AdaptiveBatchSizer.buildBatchExtractionSchema()
            }
        )
    }

    private val chatModel by lazy {
        Firebase.ai.generativeModel("gemini-3.8-flash")
    }

    private val chatSession by lazy {
        chatModel.startChat(
            history = listOf(
                content("user") { text("أنت مساعد ذكي متخصص في تحليل الكتب، استخراج النصوص، الفهارس، وتشكيل الكلمات العربية بدقة.") },
                content("model") { text("أهلاً بك! أنا جاهز لمساعدتك في تحليل الكتب، استخراج الفهارس، وقراءة النصوص العربية والإنجليزية بدقة تامة مع التشكيل.") }
            )
        )
    }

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

    private val _engineMode = MutableStateFlow(ExtractionEngineMode.AI_CLOUD)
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
        engineMode: ExtractionEngineMode = _engineMode.value
    ) {
        val doc = _selectedPdf.value ?: run {
            _batchErrorMessage.value = "يرجى اختيار ملف PDF أولاً."
            return
        }
        if (_isBatchRunning.value) return

        val profile = _deviceBatchProfile.value ?: AdaptiveBatchSizer.detectDeviceProfile(context).also {
            _deviceBatchProfile.value = it
        }
        val extractionRepo = getExtractionRepository(context)
        val runner = BookBatchRunner(
            pdfRepository = pdfRepository,
            extractionRepository = extractionRepo,
            structuredModelProvider = { structuredBatchModel },
            localTextExtractor = localTextExtractor
        )
        val jobBatchSize = if (engineMode == ExtractionEngineMode.LOCAL_OFFLINE) 5 else profile.batchSize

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
                } else if (engineMode == ExtractionEngineMode.LOCAL_OFFLINE) {
                    runner.executeLocalQueue(
                        context = context,
                        document = doc,
                        pageQueue = remainingPages,
                        chunkSize = jobBatchSize,
                        onProgress = { progressUpdate ->
                            _batchProgress.value = progressUpdate
                        }
                    )
                } else {
                    runner.executeQueue(
                        context = context,
                        document = doc,
                        mode = mode,
                        pageQueue = remainingPages,
                        profile = profile,
                        onProgress = { progressUpdate ->
                            _batchProgress.value = progressUpdate
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Full book batch extraction failed", e)
                _batchErrorMessage.value = e.localizedMessage ?: "حدث خطأ أثناء المعالجة المتسلسلة."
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
        engineMode: ExtractionEngineMode = _engineMode.value
    ) {
        val doc = _selectedPdf.value ?: return
        val currentJob = _activeJob.value ?: return
        if (_isBatchRunning.value) return

        val mode = runCatching { PdfAnalysisMode.valueOf(currentJob.modeName) }
            .getOrDefault(PdfAnalysisMode.EXTRACT_TEXT)
        val profile = _deviceBatchProfile.value ?: AdaptiveBatchSizer.detectDeviceProfile(context)
        val extractionRepo = getExtractionRepository(context)
        val runner = BookBatchRunner(
            pdfRepository = pdfRepository,
            extractionRepository = extractionRepo,
            structuredModelProvider = { structuredBatchModel },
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
                    if (engineMode == ExtractionEngineMode.LOCAL_OFFLINE) {
                        runner.executeLocalQueue(
                            context = context,
                            document = doc,
                            pageQueue = failedPages,
                            chunkSize = 5,
                            onProgress = { progressUpdate ->
                                _batchProgress.value = progressUpdate
                            }
                        )
                    } else {
                        runner.executeQueue(
                            context = context,
                            document = doc,
                            mode = mode,
                            pageQueue = failedPages,
                            profile = profile,
                            onProgress = { progressUpdate ->
                                _batchProgress.value = progressUpdate
                            }
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Retry failed pages error", e)
                _batchErrorMessage.value = e.localizedMessage ?: "فشلت إعادة محاولة الصفحات."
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
        engineMode: ExtractionEngineMode = _engineMode.value
    ) {
        val doc = _selectedPdf.value
        if (doc == null) {
            _pdfUiState.value = UiState.Error("يرجى اختيار ملف PDF من الجهاز أولاً.")
            return
        }

        if (engineMode == ExtractionEngineMode.LOCAL_OFFLINE) {
            analyzeSelectedPdfLocally(
                context = context,
                doc = doc,
                mode = mode,
                usePageRange = usePageRange,
                startPageInput = startPageInput,
                endPageInput = endPageInput
            )
            return
        }

        pdfAnalysisJob?.cancel()
        pdfAnalysisJob = viewModelScope.launch {
            _pdfUiState.value = UiState.Loading(
                progress = 0.05f,
                statusMessage = "جاري تحضير عملية التحليل..."
            )
            try {
                val uri = Uri.parse(doc.uriString)
                val basePrompt = when (mode) {
                    PdfAnalysisMode.SUMMARIZE -> "قم بتلخيص هذا الكتاب أو المستند بشكل شامل مع ذكر النقاط الرئيسية والأفكار الأساسية باللغة العربية."
                    PdfAnalysisMode.TOC -> "قم باستخراج فهرس المحتويات (الفصول والأقسام ورقم الصفحة إن وجد) بدقة من هذا المستند على شكل قائمة منظمة وواضحة باللغة العربية."
                    PdfAnalysisMode.EXTRACT_TEXT -> "استخرج جميع النصوص المهمة المكتوبة باللغة العربية أو الإنجليزية من هذا المستند ونظّمها بشكل منسق مع الحفاظ على التشكيل إن وجد."
                }

                val shouldUsePageRange = usePageRange || doc.requiresPageRangeForAi
                val accumulatedText = StringBuilder()

                if (shouldUsePageRange) {
                    when (val validation = LocalPdfRepository.validatePageRange(startPageInput, endPageInput, doc.pageCount)) {
                        is PageRangeValidationResult.Invalid -> {
                            _pdfUiState.value = UiState.Error(validation.errorMessage)
                            return@launch
                        }
                        is PageRangeValidationResult.Valid -> {
                            val totalInBatch = (validation.endPage - validation.startPage + 1).coerceAtLeast(1)
                            _pdfUiState.value = UiState.Loading(
                                progress = 0.05f,
                                statusMessage = "جاري تجهيز وتصيير الصفحات...",
                                currentPage = 0,
                                totalPages = totalInBatch
                            )

                            val pageBitmaps = pdfRepository.renderPageRangeToBitmaps(
                                context = context,
                                uri = uri,
                                startPageOneBased = validation.startPage,
                                endPageOneBased = validation.endPage,
                                onPageRendered = { current, total ->
                                    val renderFraction = (current.toFloat() / total.toFloat()) * 0.45f
                                    _pdfUiState.value = UiState.Loading(
                                        progress = (0.05f + renderFraction).coerceIn(0.05f, 0.50f),
                                        statusMessage = "جاري تجهيز الصفحة $current من $total...",
                                        currentPage = current,
                                        totalPages = total
                                    )
                                }
                            )

                            _pdfUiState.value = UiState.Loading(
                                progress = 0.55f,
                                statusMessage = "جاري تحليل الصفحات واستخراج النصوص...",
                                currentPage = totalInBatch,
                                totalPages = totalInBatch
                            )

                            val pagePrompt = "$basePrompt\n(الصفحات المرفقة من ${validation.startPage} إلى ${validation.endPage} من كتاب '${doc.displayName}')"
                            var chunkCount = 0
                            withTimeout(60_000L) {
                                model.generateContentStream(
                                    content {
                                        pageBitmaps.forEach { bitmap -> image(bitmap) }
                                        text(pagePrompt)
                                    }
                                ).collect { chunk ->
                                    val chunkText = chunk.text.orEmpty()
                                    if (chunkText.isNotEmpty()) {
                                        accumulatedText.append(chunkText)
                                        chunkCount++
                                        val streamProgress = (0.60f + (chunkCount * 0.05f)).coerceAtMost(0.95f)
                                        _pdfUiState.value = UiState.Loading(
                                            progress = streamProgress,
                                            statusMessage = "جاري استلام واستخراج النصوص...",
                                            currentPage = totalInBatch,
                                            totalPages = totalInBatch,
                                            streamedPreview = accumulatedText.toString()
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    _pdfUiState.value = UiState.Loading(
                        progress = 0.10f,
                        statusMessage = "جاري قراءة ملف الـ PDF..."
                    )
                    val bytes = pdfRepository.readPdfBytesForInline(
                        context = context,
                        uri = uri,
                        expectedSizeBytes = doc.sizeBytes,
                        onProgress = { readFraction ->
                            _pdfUiState.value = UiState.Loading(
                                progress = (0.10f + readFraction * 0.30f).coerceIn(0.10f, 0.40f),
                                statusMessage = "جاري تجهيز ملف الـ PDF للرفع..."
                            )
                        }
                    )

                    _pdfUiState.value = UiState.Loading(
                        progress = 0.45f,
                        statusMessage = "جاري تحليل المستند واستخراج النصوص..."
                    )

                    var chunkCount = 0
                    withTimeout(60_000L) {
                        model.generateContentStream(
                            content {
                                inlineData(bytes, "application/pdf")
                                text(basePrompt)
                            }
                        ).collect { chunk ->
                            val chunkText = chunk.text.orEmpty()
                            if (chunkText.isNotEmpty()) {
                                accumulatedText.append(chunkText)
                                chunkCount++
                                val streamProgress = (0.50f + (chunkCount * 0.05f)).coerceAtMost(0.95f)
                                _pdfUiState.value = UiState.Loading(
                                    progress = streamProgress,
                                    statusMessage = "جاري استلام واستخراج النصوص...",
                                    streamedPreview = accumulatedText.toString()
                                )
                            }
                        }
                    }
                }

                val textResult = accumulatedText.toString()
                if (textResult.isNotBlank()) {
                    _pdfUiState.value = UiState.Success(textResult, mode.labelAr)
                } else {
                    _pdfUiState.value = UiState.Error("أرجع النموذج نتيجة فارغة.")
                }
            } catch (e: PdfTooLargeException) {
                Log.w(TAG, "PDF too large for inline upload", e)
                _pdfUiState.value = UiState.Error(e.message ?: "حجم الملف كبير جداً، استخدم نطاق الصفحات.")
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "PDF analysis timed out", e)
                _pdfUiState.value = UiState.Error("انتهت مهلة التحليل (60 ثانية). جرب اختيار عدد صفحات أقل.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "PDF analysis failed", e)
                _pdfUiState.value = UiState.Error(e.localizedMessage ?: "حدث خطأ أثناء تحليل الـ PDF.")
            }
        }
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
        imageAnalysisJob?.cancel()
        imageAnalysisJob = viewModelScope.launch {
            _imageUiState.value = UiState.Loading(
                progress = 0.20f,
                statusMessage = "جاري قراءة وتجهيز الصورة..."
            )
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                } ?: throw IllegalStateException("تعذر قراءة الصورة")

                val prompt = when (taskType) {
                    "OCR_DIACRITICS" -> "قم باستخراج جميع النص الموجود في الصورة بدقة تامة مع إضافة التشكيل الكامل (الفتحة، الضمة، الكسرة، الشدة، السكون) على الحروف العربية كما ينبغي لغوياً."
                    "EXPLAIN" -> "اشرح محتوى هذه الصورة التعليمية أو النصية بوضوح وتفصيل باللغة العربية."
                    else -> "ترجم النص الموجود في الصورة إلى العربية مع الحفاظ على المعنى والدقة."
                }

                _imageUiState.value = UiState.Loading(
                    progress = 0.45f,
                    statusMessage = "جاري استخراج النصوص والتشكيل من الصورة..."
                )

                val accumulatedText = StringBuilder()
                var chunkCount = 0
                withTimeout(60_000L) {
                    model.generateContentStream(
                        content {
                            image(bitmap)
                            text(prompt)
                        }
                    ).collect { chunk ->
                        val chunkText = chunk.text.orEmpty()
                        if (chunkText.isNotEmpty()) {
                            accumulatedText.append(chunkText)
                            chunkCount++
                            val streamProgress = (0.50f + (chunkCount * 0.06f)).coerceAtMost(0.95f)
                            _imageUiState.value = UiState.Loading(
                                progress = streamProgress,
                                statusMessage = "جاري استلام النص المستخرج...",
                                streamedPreview = accumulatedText.toString()
                            )
                        }
                    }
                }

                val textResult = accumulatedText.toString()
                if (textResult.isNotBlank()) {
                    _imageUiState.value = UiState.Success(
                        textResult,
                        when (taskType) {
                            "OCR_DIACRITICS" -> "النصوص المستخرجة مع التشكيل"
                            "EXPLAIN" -> "شرح محتوى الصورة"
                            else -> "الترجمة"
                        }
                    )
                } else {
                    _imageUiState.value = UiState.Error("أرجع النموذج نتيجة فارغة.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Image analysis timed out", e)
                _imageUiState.value = UiState.Error("انتهت مهلة تحليل الصورة.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image analysis failed", e)
                _imageUiState.value = UiState.Error(e.localizedMessage ?: "حدث خطأ أثناء تحليل الصورة.")
            }
        }
    }

    fun sendChatMessage(messageText: String) {
        if (messageText.isBlank()) return
        viewModelScope.launch {
            val currentList = _chatMessages.value.toMutableList()
            currentList.add(ChatState.Message("user", messageText))
            _chatMessages.value = currentList

            try {
                val response = withTimeout(45_000L) {
                    chatSession.sendMessage(messageText)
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
