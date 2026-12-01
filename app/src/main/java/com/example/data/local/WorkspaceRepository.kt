package com.example.data.local

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.workspace.BookIdentityInput
import com.example.workspace.BookIndexIntakeDraft
import com.example.workspace.BookMetadataMapper
import com.example.workspace.PageImageIntegrityStatus
import com.example.workspace.PdfBookImageRenderer
import com.example.workspace.WorkspaceImagesScanResult
import com.example.workspace.WorkspacePathContract
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.IOException

class DuplicateWorkspaceException(val workspacePath: String) :
    IllegalStateException("يوجد كتاب مسجل مسبقاً بهذه الهوية ($workspacePath). فعّل خيار الاستبدال أو احذف النسخة السابقة أولاً.")

data class WorkspaceRegistrationOutcome(
    val workspace: BookWorkspaceEntity,
    val sourcePdfDeleted: Boolean
)

class WorkspaceRepository(
    private val dao: WorkspaceDao,
    private val imageRenderer: PdfBookImageRenderer = PdfBookImageRenderer()
) {

    fun observeActiveSubjects(): Flow<List<WorkspaceSubjectEntity>> = dao.observeActiveSubjects()

    fun observeActiveComponents(): Flow<List<WorkspaceComponentEntity>> = dao.observeActiveComponents()

    fun observeAllWorkspaces(): Flow<List<BookWorkspaceEntity>> = dao.observeAllWorkspaces()

    fun observeWorkspace(workspacePath: String): Flow<BookWorkspaceEntity?> = dao.observeWorkspace(workspacePath)

    fun observeUnitsWithLessons(workspacePath: String): Flow<List<UnitWithLessons>> =
        dao.observeUnitsWithLessons(workspacePath)

    suspend fun getWorkspace(workspacePath: String): BookWorkspaceEntity? = dao.getWorkspace(workspacePath)

    suspend fun getUnitsWithLessons(workspacePath: String): List<UnitWithLessons> =
        dao.getUnitsWithLessons(workspacePath)

    suspend fun getLessonPageLinks(lessonId: String): List<BookLessonPageLinkEntity> =
        dao.getLessonPageLinks(lessonId)

    fun scanWorkspaceImages(
        context: Context,
        workspacePath: String,
        expectedImageCount: Int
    ): WorkspaceImagesScanResult {
        return PdfBookImageRenderer.scanWorkspaceImages(
            context = context,
            workspacePath = workspacePath,
            expectedImageCount = expectedImageCount
        )
    }

    suspend fun ensureCatalogSeeded() {
        val existingSubjects = dao.getActiveSubjects()
        if (existingSubjects.isEmpty()) {
            dao.insertSubjectsIgnore(
                BookMetadataMapper.defaultSubjects.map {
                    WorkspaceSubjectEntity(key = it.key, nameAr = it.nameAr, isActive = true, sortOrder = it.sortOrder)
                }
            )
        }
        val existingComponents = dao.getActiveComponents()
        if (existingComponents.isEmpty()) {
            dao.insertComponentsIgnore(
                BookMetadataMapper.defaultComponents.map {
                    WorkspaceComponentEntity(key = it.key, nameAr = it.nameAr, isActive = true, sortOrder = it.sortOrder)
                }
            )
        }
    }

    suspend fun addCustomSubject(rawKey: String, nameAr: String): WorkspaceSubjectEntity {
        val key = WorkspacePathContract.normalizeKey(rawKey)
        require(WorkspacePathContract.isValidCatalogKey(key)) {
            "رمز المادة يجب أن يبدأ بحرف إنجليزي كبير ويحتوي على أحرف أو أرقام أو _ (2 إلى 24 حرفاً)."
        }
        require(nameAr.isNotBlank()) { "يرجى إدخال اسم المادة بالعربية." }
        val nextOrder = (dao.getActiveSubjects().maxOfOrNull { it.sortOrder } ?: 0) + 1
        val entity = WorkspaceSubjectEntity(key = key, nameAr = nameAr.trim(), isActive = true, sortOrder = nextOrder)
        dao.upsertSubject(entity)
        return entity
    }

    suspend fun addCustomComponent(rawKey: String, nameAr: String): WorkspaceComponentEntity {
        val key = WorkspacePathContract.normalizeKey(rawKey)
        require(WorkspacePathContract.isValidCatalogKey(key)) {
            "رمز القسم يجب أن يبدأ بحرف إنجليزي كبير ويحتوي على أحرف أو أرقام أو _ (2 إلى 24 حرفاً)."
        }
        require(nameAr.isNotBlank()) { "يرجى إدخال اسم القسم بالعربية." }
        val nextOrder = (dao.getActiveComponents().maxOfOrNull { it.sortOrder } ?: 0) + 1
        val entity = WorkspaceComponentEntity(key = key, nameAr = nameAr.trim(), isActive = true, sortOrder = nextOrder)
        dao.upsertComponent(entity)
        return entity
    }

    /**
     * Stage 1: Independent book registration.
     * Prevents silent duplicate identity overwrite, validates identity against Room catalog,
     * verifies source PDF SHA-256, renders cover.png + 1.png..N.png into images/, verifies image integrity,
     * commits book metadata to Room, and optionally deletes the source PDF ONLY after full success.
     */
    suspend fun registerBookWorkspaceWithOutcome(
        context: Context,
        identityInput: BookIdentityInput,
        sourceUri: Uri,
        sourceDisplayName: String,
        allowReplace: Boolean = false,
        deleteSourceOnSuccess: Boolean = false,
        onConversionProgress: (currentPdfPage: Int, totalPdfPages: Int) -> Unit = { _, _ -> }
    ): WorkspaceRegistrationOutcome {
        ensureCatalogSeeded()

        val norm = identityInput.normalized()
        val subjects = dao.getActiveSubjects()
        val components = dao.getActiveComponents()

        val validationErrors = WorkspacePathContract.validateBookIdentity(
            input = norm,
            activeSubjectKeys = subjects.map { it.key }.toSet(),
            activeComponentKeys = components.map { it.key }.toSet()
        )
        if (validationErrors.isNotEmpty()) {
            throw IllegalArgumentException(validationErrors.joinToString("\n"))
        }

        val workspacePath = WorkspacePathContract.buildPath(norm)
        if (!allowReplace && dao.getWorkspace(workspacePath) != null) {
            throw DuplicateWorkspaceException(workspacePath)
        }

        val conversionResult = imageRenderer.verifyAndConvertPdfToImages(
            context = context,
            uri = sourceUri,
            workspacePath = workspacePath,
            expectedSourceSha256 = norm.expectedSourceSha256,
            onProgress = onConversionProgress
        )

        val subjectName = subjects.firstOrNull { it.key == norm.subjectKey }?.nameAr
        val componentName = norm.componentKey?.let { key -> components.firstOrNull { it.key == key }?.nameAr }
        val displayTitle = BookMetadataMapper.defaultDisplayTitle(norm, subjectName, componentName)
        val now = System.currentTimeMillis()

        val workspace = BookWorkspaceEntity(
            workspacePath = workspacePath,
            gradeKey = norm.gradeKey,
            editionKey = norm.editionKey,
            subjectKey = norm.subjectKey,
            componentKey = norm.componentKey,
            partKey = norm.partKey,
            displayTitle = displayTitle,
            sourceUriString = sourceUri.toString(),
            sourceDisplayName = sourceDisplayName,
            sourceSha256 = conversionResult.sourceSha256,
            totalPdfPages = conversionResult.totalPdfPages,
            totalImagePages = conversionResult.totalImagePages,
            indexStatus = BookIndexStatus.UNINDEXED.name,
            selectedIndexPagesCsv = "",
            createdAt = now,
            updatedAt = now
        )

        dao.upsertWorkspace(workspace)

        val deleted = if (deleteSourceOnSuccess) {
            tryDeleteSourcePdf(context, sourceUri)
        } else {
            false
        }
        return WorkspaceRegistrationOutcome(workspace = workspace, sourcePdfDeleted = deleted)
    }

    suspend fun registerBookWorkspace(
        context: Context,
        identityInput: BookIdentityInput,
        sourceUri: Uri,
        sourceDisplayName: String,
        allowReplace: Boolean = false,
        deleteSourceOnSuccess: Boolean = false,
        onConversionProgress: (currentPdfPage: Int, totalPdfPages: Int) -> Unit = { _, _ -> }
    ): BookWorkspaceEntity {
        return registerBookWorkspaceWithOutcome(
            context = context,
            identityInput = identityInput,
            sourceUri = sourceUri,
            sourceDisplayName = sourceDisplayName,
            allowReplace = allowReplace,
            deleteSourceOnSuccess = deleteSourceOnSuccess,
            onConversionProgress = onConversionProgress
        ).workspace
    }

    private fun tryDeleteSourcePdf(context: Context, sourceUri: Uri): Boolean {
        return runCatching {
            when (sourceUri.scheme) {
                "file" -> sourceUri.path?.let { File(it).delete() } ?: false
                else -> DocumentFile.fromSingleUri(context, sourceUri)?.delete() ?: false
            }
        }.getOrDefault(false)
    }

    /**
     * Stage 3: Approve reviewed AI draft and link each lesson's image range (1..N)
     * directly to images/{N}.png on disk while storing printed book pages separately.
     * Reports sequence gaps explicitly instead of renumbering images.
     */
    suspend fun approveAndSaveIndexDraft(context: Context, draft: BookIndexIntakeDraft) {
        val workspace = dao.getWorkspace(draft.workspacePath)
            ?: throw IOException("الكتاب غير مسجل في مساحة العمل (${draft.workspacePath}).")

        val errors = draft.copy(totalImagePages = workspace.totalImagePages).validationErrors()
        if (errors.isNotEmpty()) {
            throw IllegalArgumentException(errors.joinToString("\n"))
        }

        val scanResult = scanWorkspaceImages(
            context = context,
            workspacePath = workspace.workspacePath,
            expectedImageCount = workspace.totalImagePages
        )
        val slotsByImageNum = scanResult.slots.associateBy { it.imageNumber }
        if (slotsByImageNum.isEmpty()) {
            throw IOException("لا توجد صور صفحات محتوى (1.png..N.png) لربط الدروس بها.")
        }

        val unitEntities = mutableListOf<BookIndexUnitEntity>()
        val lessonEntities = mutableListOf<BookIndexLessonEntity>()
        val linkEntities = mutableListOf<BookLessonPageLinkEntity>()

        draft.units.forEachIndexed { unitIdx, unitDraft ->
            val unitEntity = BookIndexUnitEntity(
                id = unitDraft.id,
                workspacePath = workspace.workspacePath,
                unitOrder = unitIdx + 1,
                title = unitDraft.title.trim()
            )
            unitEntities.add(unitEntity)

            unitDraft.lessons.forEachIndexed { lessonIdx, lessonDraft ->
                val lessonEntity = BookIndexLessonEntity(
                    id = lessonDraft.id,
                    unitId = unitEntity.id,
                    workspacePath = workspace.workspacePath,
                    lessonOrder = lessonIdx + 1,
                    title = lessonDraft.title.trim(),
                    startImagePage = lessonDraft.startImagePage,
                    endImagePage = lessonDraft.endImagePage,
                    printedStartPage = lessonDraft.printedStartPage,
                    printedEndPage = lessonDraft.printedEndPage
                )
                lessonEntities.add(lessonEntity)

                for (imageNum in lessonDraft.startImagePage..lessonDraft.endImagePage) {
                    val slot = slotsByImageNum[imageNum]
                        ?: throw IllegalStateException("الصورة رقم $imageNum خارج نطاق الكتاب.")
                    if (slot.status != PageImageIntegrityStatus.VALID) {
                        throw IllegalStateException(
                            "فجوة أو تلف عند الصورة رقم $imageNum (${slot.file.name}) أثناء ربط الدرس «${lessonEntity.title}»؛ لا تتم إعادة ترقيم الصور."
                        )
                    }
                    linkEntities.add(
                        BookLessonPageLinkEntity(
                            lessonId = lessonEntity.id,
                            workspacePath = workspace.workspacePath,
                            imageNumber = imageNum,
                            sourcePdfPageNumber = slot.sourcePdfPageNumber,
                            imagePath = slot.file.absolutePath
                        )
                    )
                }
            }
        }

        dao.commitApprovedIndexAndLinks(
            workspacePath = workspace.workspacePath,
            selectedIndexPagesCsv = draft.selectedIndexImagePages.distinct().sorted().joinToString(","),
            units = unitEntities,
            lessons = lessonEntities,
            links = linkEntities
        )
    }

    suspend fun deleteWorkspace(context: Context, workspacePath: String) {
        dao.deleteWorkspace(workspacePath)
        PdfBookImageRenderer.deleteWorkspaceFiles(context, workspacePath)
    }
}
