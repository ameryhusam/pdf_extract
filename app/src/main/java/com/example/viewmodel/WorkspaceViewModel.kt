package com.example.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BookExtractionDatabase
import com.example.data.local.BookLessonPageLinkEntity
import com.example.data.local.BookWorkspaceEntity
import com.example.data.local.UnitWithLessons
import com.example.data.local.WorkspaceComponentEntity
import com.example.data.local.WorkspaceRepository
import com.example.data.local.WorkspaceSubjectEntity
import com.example.pdf.LocalPdfDocument
import com.example.pdf.LocalPdfRepository
import com.example.pdf.PdfLoadResult
import com.example.workspace.BookIdentityInput
import com.example.workspace.BookIndexAiService
import com.example.workspace.BookIndexIntakeDraft
import com.example.workspace.BookIndexLessonDraft
import com.example.workspace.BookIndexUnitDraft
import com.example.workspace.PdfBookImageRenderer
import com.example.workspace.WorkspaceImagesScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val TAG = "WorkspaceViewModel"

sealed interface WorkspaceRegistrationState {
    data object Idle : WorkspaceRegistrationState
    data class Converting(val currentPage: Int, val totalPages: Int, val message: String) : WorkspaceRegistrationState
    data class Registered(val workspace: BookWorkspaceEntity, val sourcePdfDeleted: Boolean = false) : WorkspaceRegistrationState
    data class Error(val message: String) : WorkspaceRegistrationState
}

sealed interface WorkspaceAiIndexState {
    data object Idle : WorkspaceAiIndexState
    data class Extracting(val selectedPagesCount: Int) : WorkspaceAiIndexState
    data class DraftReady(val draft: BookIndexIntakeDraft) : WorkspaceAiIndexState
    data class Approved(val workspacePath: String, val unitsCount: Int, val lessonsCount: Int) : WorkspaceAiIndexState
    data class Error(val message: String) : WorkspaceAiIndexState
}

sealed interface LessonStudyUiState {
    data object Idle : LessonStudyUiState
    data object Loading : LessonStudyUiState
    data class Ready(val lessonTitle: String, val summary: String) : LessonStudyUiState
    data class Error(val message: String) : LessonStudyUiState
}

class WorkspaceViewModel(
    private val pdfRepository: LocalPdfRepository = LocalPdfRepository(),
    private val injectedWorkspaceRepository: WorkspaceRepository? = null,
    private val aiIndexService: BookIndexAiService = BookIndexAiService()
) : ViewModel() {

    private var catalogInitialized = false
    private var catalogJobsStarted = false
    private var workspaceDetailJob: Job? = null
    private var registrationJob: Job? = null
    private var aiIndexJob: Job? = null
    private var lessonStudyJob: Job? = null

    private val _subjects = MutableStateFlow<List<WorkspaceSubjectEntity>>(emptyList())
    val subjects: StateFlow<List<WorkspaceSubjectEntity>> = _subjects.asStateFlow()

    private val _components = MutableStateFlow<List<WorkspaceComponentEntity>>(emptyList())
    val components: StateFlow<List<WorkspaceComponentEntity>> = _components.asStateFlow()

    private val _workspaces = MutableStateFlow<List<BookWorkspaceEntity>>(emptyList())
    val workspaces: StateFlow<List<BookWorkspaceEntity>> = _workspaces.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _identityInput = MutableStateFlow(
        BookIdentityInput(
            gradeKey = "G07",
            editionKey = "2026",
            subjectKey = "ARAB",
            componentKey = null,
            partKey = "P01"
        )
    )
    val identityInput: StateFlow<BookIdentityInput> = _identityInput.asStateFlow()

    private val _allowReplaceExisting = MutableStateFlow(false)
    val allowReplaceExisting: StateFlow<Boolean> = _allowReplaceExisting.asStateFlow()

    private val _deleteSourcePdfOnSuccess = MutableStateFlow(false)
    val deleteSourcePdfOnSuccess: StateFlow<Boolean> = _deleteSourcePdfOnSuccess.asStateFlow()

    private val _pickedPdf = MutableStateFlow<LocalPdfDocument?>(null)
    val pickedPdf: StateFlow<LocalPdfDocument?> = _pickedPdf.asStateFlow()

    private val _pickedPdfError = MutableStateFlow<String?>(null)
    val pickedPdfError: StateFlow<String?> = _pickedPdfError.asStateFlow()

    private val _registrationState = MutableStateFlow<WorkspaceRegistrationState>(WorkspaceRegistrationState.Idle)
    val registrationState: StateFlow<WorkspaceRegistrationState> = _registrationState.asStateFlow()

    private val _activeWorkspace = MutableStateFlow<BookWorkspaceEntity?>(null)
    val activeWorkspace: StateFlow<BookWorkspaceEntity?> = _activeWorkspace.asStateFlow()

    private val _imageScanResult = MutableStateFlow<WorkspaceImagesScanResult?>(null)
    val imageScanResult: StateFlow<WorkspaceImagesScanResult?> = _imageScanResult.asStateFlow()

    private val _currentViewerImagePage = MutableStateFlow(1)
    val currentViewerImagePage: StateFlow<Int> = _currentViewerImagePage.asStateFlow()

    private val _selectedIndexImagePages = MutableStateFlow<Set<Int>>(emptySet())
    val selectedIndexImagePages: StateFlow<Set<Int>> = _selectedIndexImagePages.asStateFlow()

    private val _unitsWithLessons = MutableStateFlow<List<UnitWithLessons>>(emptyList())
    val unitsWithLessons: StateFlow<List<UnitWithLessons>> = _unitsWithLessons.asStateFlow()

    private val _aiIndexState = MutableStateFlow<WorkspaceAiIndexState>(WorkspaceAiIndexState.Idle)
    val aiIndexState: StateFlow<WorkspaceAiIndexState> = _aiIndexState.asStateFlow()

    private val _lessonLinkedPages = MutableStateFlow<List<BookLessonPageLinkEntity>>(emptyList())
    val lessonLinkedPages: StateFlow<List<BookLessonPageLinkEntity>> = _lessonLinkedPages.asStateFlow()

    private val _selectedLessonTitle = MutableStateFlow<String?>(null)
    val selectedLessonTitle: StateFlow<String?> = _selectedLessonTitle.asStateFlow()

    private val _lessonStudyState = MutableStateFlow<LessonStudyUiState>(LessonStudyUiState.Idle)
    val lessonStudyState: StateFlow<LessonStudyUiState> = _lessonStudyState.asStateFlow()

    private fun repository(context: Context): WorkspaceRepository {
        return injectedWorkspaceRepository
            ?: WorkspaceRepository(BookExtractionDatabase.getInstance(context).workspaceDao())
    }

    fun initializeCatalog(context: Context) {
        val repo = repository(context)
        if (!catalogInitialized) {
            catalogInitialized = true
            viewModelScope.launch {
                repo.ensureCatalogSeeded()
            }
        }
        if (!catalogJobsStarted) {
            catalogJobsStarted = true
            viewModelScope.launch {
                repo.observeActiveSubjects().collectLatest { _subjects.value = it }
            }
            viewModelScope.launch {
                repo.observeActiveComponents().collectLatest { _components.value = it }
            }
            viewModelScope.launch {
                repo.observeAllWorkspaces().collectLatest { _workspaces.value = it }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setAllowReplaceExisting(allow: Boolean) {
        _allowReplaceExisting.value = allow
    }

    fun setDeleteSourcePdfOnSuccess(delete: Boolean) {
        _deleteSourcePdfOnSuccess.value = delete
    }

    fun updateIdentityInput(transform: (BookIdentityInput) -> BookIdentityInput) {
        _identityInput.value = transform(_identityInput.value)
    }

    fun addCustomSubject(context: Context, key: String, nameAr: String, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val created = repository(context).addCustomSubject(key, nameAr)
                _identityInput.value = _identityInput.value.copy(subjectKey = created.key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.localizedMessage ?: "تعذر إضافة المادة.")
            }
        }
    }

    fun addCustomComponent(context: Context, key: String, nameAr: String, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val created = repository(context).addCustomComponent(key, nameAr)
                _identityInput.value = _identityInput.value.copy(componentKey = created.key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.localizedMessage ?: "تعذر إضافة القسم.")
            }
        }
    }

    fun onWorkspacePdfPicked(context: Context, uri: Uri) {
        viewModelScope.launch {
            _pickedPdfError.value = null
            when (val result = pdfRepository.inspectPdfDocument(context, uri)) {
                is PdfLoadResult.Success -> {
                    _pickedPdf.value = result.document
                    _registrationState.value = WorkspaceRegistrationState.Idle
                }
                is PdfLoadResult.Error -> {
                    _pickedPdf.value = null
                    _pickedPdfError.value = result.message
                }
            }
        }
    }

    fun registerPickedBookWorkspace(context: Context) {
        val doc = _pickedPdf.value ?: run {
            _registrationState.value = WorkspaceRegistrationState.Error("يرجى اختيار ملف PDF أولاً.")
            return
        }
        val repo = repository(context)
        registrationJob?.cancel()
        registrationJob = viewModelScope.launch {
            _registrationState.value = WorkspaceRegistrationState.Converting(0, doc.pageCount, "جاري التحقق من سلامة الملف وتحويل الصفحات إلى صور PNG...")
            try {
                val outcome = repo.registerBookWorkspaceWithOutcome(
                    context = context,
                    identityInput = _identityInput.value,
                    sourceUri = Uri.parse(doc.uriString),
                    sourceDisplayName = doc.displayName,
                    allowReplace = _allowReplaceExisting.value,
                    deleteSourceOnSuccess = _deleteSourcePdfOnSuccess.value,
                    onConversionProgress = { current, total ->
                        _registrationState.value = WorkspaceRegistrationState.Converting(
                            currentPage = current,
                            totalPages = total,
                            message = if (current == 1) {
                                "جاري استخراج صورة الغلاف cover.png (1 من $total)..."
                            } else {
                                "جاري تحويل الصفحة $current من $total إلى الصورة ${current - 1}.png..."
                            }
                        )
                    }
                )
                if (outcome.sourcePdfDeleted) {
                    _pickedPdf.value = null
                }
                _registrationState.value = WorkspaceRegistrationState.Registered(
                    workspace = outcome.workspace,
                    sourcePdfDeleted = outcome.sourcePdfDeleted
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Book workspace registration failed", e)
                _registrationState.value = WorkspaceRegistrationState.Error(
                    e.localizedMessage ?: "فشل تسجيل الكتاب وتحويل صوره."
                )
            }
        }
    }

    fun openWorkspace(context: Context, workspacePath: String) {
        val repo = repository(context)
        val appContext = context.applicationContext
        workspaceDetailJob?.cancel()
        _currentViewerImagePage.value = 1
        _selectedIndexImagePages.value = emptySet()
        _aiIndexState.value = WorkspaceAiIndexState.Idle
        _lessonLinkedPages.value = emptyList()
        _selectedLessonTitle.value = null
        _lessonStudyState.value = LessonStudyUiState.Idle
        _imageScanResult.value = null

        workspaceDetailJob = viewModelScope.launch {
            launch {
                repo.observeWorkspace(workspacePath).collectLatest { ws ->
                    _activeWorkspace.value = ws
                    _imageScanResult.value = if (ws != null) {
                        withContext(Dispatchers.IO) {
                            repo.scanWorkspaceImages(appContext, ws.workspacePath, ws.totalImagePages)
                        }
                    } else {
                        null
                    }
                }
            }
            launch {
                repo.observeUnitsWithLessons(workspacePath).collectLatest { units ->
                    _unitsWithLessons.value = units
                }
            }
        }
    }

    fun refreshWorkspaceImages(context: Context) {
        val ws = _activeWorkspace.value ?: return
        val appContext = context.applicationContext
        val repo = repository(appContext)
        viewModelScope.launch {
            _imageScanResult.value = withContext(Dispatchers.IO) {
                repo.scanWorkspaceImages(appContext, ws.workspacePath, ws.totalImagePages)
            }
        }
    }

    fun closeWorkspace() {
        workspaceDetailJob?.cancel()
        workspaceDetailJob = null
        lessonStudyJob?.cancel()
        _activeWorkspace.value = null
        _imageScanResult.value = null
        _selectedIndexImagePages.value = emptySet()
        _unitsWithLessons.value = emptyList()
        _aiIndexState.value = WorkspaceAiIndexState.Idle
        _lessonLinkedPages.value = emptyList()
        _selectedLessonTitle.value = null
        _lessonStudyState.value = LessonStudyUiState.Idle
    }

    fun deleteWorkspace(context: Context, workspacePath: String) {
        viewModelScope.launch {
            repository(context).deleteWorkspace(context, workspacePath)
            if (_activeWorkspace.value?.workspacePath == workspacePath) {
                closeWorkspace()
            }
        }
    }

    fun setViewerImagePage(imageNumber: Int) {
        val total = _activeWorkspace.value?.totalImagePages?.coerceAtLeast(1) ?: 1
        _currentViewerImagePage.value = imageNumber.coerceIn(1, total)
    }

    fun toggleIndexImageSelection(imageNumber: Int) {
        if (imageNumber <= 0) {
            _aiIndexState.value = WorkspaceAiIndexState.Error("لا يمكن تضمين صورة الغلاف (cover.png) ضمن صفحات الفهرس.")
            return
        }
        val total = _activeWorkspace.value?.totalImagePages ?: 0
        if (imageNumber > total) {
            _aiIndexState.value = WorkspaceAiIndexState.Error("رقم الصورة ($imageNumber) خارج نطاق الكتاب (1..$total).")
            return
        }
        val current = _selectedIndexImagePages.value.toMutableSet()
        if (!current.add(imageNumber)) {
            current.remove(imageNumber)
        }
        _selectedIndexImagePages.value = current
    }

    fun selectIndexImageRange(startImage: Int, endImage: Int) {
        val total = _activeWorkspace.value?.totalImagePages ?: 0
        if (startImage <= 0 || endImage <= 0) {
            _aiIndexState.value = WorkspaceAiIndexState.Error("لا يمكن تضمين صورة الغلاف (cover.png) في نطاق الفهرس؛ يبدأ الترقيم من 1.")
            return
        }
        if (startImage > endImage || endImage > total) {
            _aiIndexState.value = WorkspaceAiIndexState.Error("نطاق الفهرس ($startImage-$endImage) غير صالح لصور الكتاب (1..$total).")
            return
        }
        _selectedIndexImagePages.value = (startImage..endImage).toSet()
        if (_aiIndexState.value is WorkspaceAiIndexState.Error) {
            _aiIndexState.value = WorkspaceAiIndexState.Idle
        }
    }

    fun clearIndexPageSelection() {
        _selectedIndexImagePages.value = emptySet()
    }

    fun extractIndexWithAi(context: Context) {
        val workspace = _activeWorkspace.value ?: run {
            _aiIndexState.value = WorkspaceAiIndexState.Error("افتح كتاباً مسجلاً أولاً.")
            return
        }
        val selected = _selectedIndexImagePages.value.sorted()
        if (selected.isEmpty()) {
            _aiIndexState.value = WorkspaceAiIndexState.Error("يرجى اختيار صورة فهرس واحدة على الأقل قبل إرسال الطلب إلى الذكاء الاصطناعي.")
            return
        }
        val imagesDir = PdfBookImageRenderer.workspaceImagesDirectory(context.applicationContext, workspace.workspacePath)
        aiIndexJob?.cancel()
        aiIndexJob = viewModelScope.launch {
            _aiIndexState.value = WorkspaceAiIndexState.Extracting(selected.size)
            try {
                val draft = aiIndexService.extractIndexDraftFromSelectedPages(
                    workspace = workspace,
                    imagesDir = imagesDir,
                    selectedImageNumbers = selected
                )
                _aiIndexState.value = WorkspaceAiIndexState.DraftReady(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Independent AI index extraction failed", e)
                _aiIndexState.value = WorkspaceAiIndexState.Error(
                    e.localizedMessage ?: "فشل طلب الفهرسة من الذكاء الاصطناعي."
                )
            }
        }
    }

    fun updateDraft(transform: (BookIndexIntakeDraft) -> BookIndexIntakeDraft) {
        val current = (_aiIndexState.value as? WorkspaceAiIndexState.DraftReady)?.draft ?: return
        _aiIndexState.value = WorkspaceAiIndexState.DraftReady(transform(current))
    }

    fun updateUnitTitle(unitId: String, newTitle: String) {
        updateDraft { draft ->
            draft.copy(units = draft.units.map { if (it.id == unitId) it.copy(title = newTitle) else it })
        }
    }

    fun addUnitToDraft() {
        updateDraft { draft ->
            val nextIndex = draft.units.size + 1
            val newUnit = BookIndexUnitDraft(
                id = UUID.randomUUID().toString(),
                title = "الوحدة $nextIndex",
                lessons = listOf(
                    BookIndexLessonDraft(
                        id = UUID.randomUUID().toString(),
                        title = "درس جديد",
                        startImagePage = 1,
                        endImagePage = 1
                    )
                )
            )
            draft.copy(units = draft.units + newUnit, isUserReviewed = false)
        }
    }

    fun removeUnitFromDraft(unitId: String) {
        updateDraft { draft ->
            draft.copy(units = draft.units.filterNot { it.id == unitId }, isUserReviewed = false)
        }
    }

    fun updateLessonInDraft(
        unitId: String,
        lessonId: String,
        title: String,
        startImagePage: Int,
        endImagePage: Int,
        printedStartPage: Int? = null,
        printedEndPage: Int? = null
    ) {
        updateDraft { draft ->
            draft.copy(
                units = draft.units.map { unit ->
                    if (unit.id != unitId) unit else unit.copy(
                        lessons = unit.lessons.map { lesson ->
                            if (lesson.id == lessonId) {
                                lesson.copy(
                                    title = title,
                                    startImagePage = startImagePage,
                                    endImagePage = endImagePage,
                                    printedStartPage = printedStartPage,
                                    printedEndPage = printedEndPage
                                )
                            } else {
                                lesson
                            }
                        }
                    )
                },
                isUserReviewed = false
            )
        }
    }

    fun addLessonToDraft(unitId: String) {
        updateDraft { draft ->
            draft.copy(
                units = draft.units.map { unit ->
                    if (unit.id != unitId) unit else {
                        val lastEnd = unit.lessons.lastOrNull()?.endImagePage ?: 0
                        val nextStart = (lastEnd + 1).coerceAtMost(draft.totalImagePages.coerceAtLeast(1))
                        unit.copy(
                            lessons = unit.lessons + BookIndexLessonDraft(
                                id = UUID.randomUUID().toString(),
                                title = "درس جديد",
                                startImagePage = nextStart,
                                endImagePage = nextStart
                            )
                        )
                    }
                },
                isUserReviewed = false
            )
        }
    }

    fun removeLessonFromDraft(unitId: String, lessonId: String) {
        updateDraft { draft ->
            draft.copy(
                units = draft.units.map { unit ->
                    if (unit.id != unitId) unit else unit.copy(
                        lessons = unit.lessons.filterNot { it.id == lessonId }
                    )
                },
                isUserReviewed = false
            )
        }
    }

    fun setDraftUserReviewed(reviewed: Boolean) {
        updateDraft { it.copy(isUserReviewed = reviewed) }
    }

    fun approveDraft(context: Context) {
        val draft = (_aiIndexState.value as? WorkspaceAiIndexState.DraftReady)?.draft ?: return
        val errors = draft.validationErrors()
        if (errors.isNotEmpty()) {
            _aiIndexState.value = WorkspaceAiIndexState.DraftReady(draft)
            return
        }
        viewModelScope.launch {
            try {
                repository(context).approveAndSaveIndexDraft(context, draft)
                val totalLessons = draft.units.sumOf { it.lessons.size }
                _aiIndexState.value = WorkspaceAiIndexState.Approved(
                    workspacePath = draft.workspacePath,
                    unitsCount = draft.units.size,
                    lessonsCount = totalLessons
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Approving index draft failed", e)
                _aiIndexState.value = WorkspaceAiIndexState.Error(
                    e.localizedMessage ?: "تعذر حفظ واعتماد الفهرس."
                )
            }
        }
    }

    fun inspectLessonPages(context: Context, lessonId: String, lessonTitle: String) {
        viewModelScope.launch {
            _selectedLessonTitle.value = lessonTitle
            _lessonStudyState.value = LessonStudyUiState.Idle
            val links = repository(context).getLessonPageLinks(lessonId)
            _lessonLinkedPages.value = links
            links.firstOrNull()?.let { setViewerImagePage(it.imageNumber) }
        }
    }

    fun summarizeSelectedLesson() {
        val ws = _activeWorkspace.value ?: return
        val lessonTitle = _selectedLessonTitle.value ?: return
        val links = _lessonLinkedPages.value
        if (links.isEmpty()) {
            _lessonStudyState.value = LessonStudyUiState.Error("اختر درساً مرتبطاً بصور أولاً.")
            return
        }
        lessonStudyJob?.cancel()
        lessonStudyJob = viewModelScope.launch {
            _lessonStudyState.value = LessonStudyUiState.Loading
            try {
                val summary = aiIndexService.summarizeLessonFromLinkedImages(
                    bookTitle = ws.displayTitle,
                    lessonTitle = lessonTitle,
                    links = links
                )
                _lessonStudyState.value = LessonStudyUiState.Ready(lessonTitle, summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Lesson study summary failed", e)
                _lessonStudyState.value = LessonStudyUiState.Error(
                    e.localizedMessage ?: "تعذر تلخيص الدرس من الصور."
                )
            }
        }
    }
}
