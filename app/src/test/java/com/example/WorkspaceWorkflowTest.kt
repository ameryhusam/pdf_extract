package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BookExtractionDatabase
import com.example.data.local.BookIndexStatus
import com.example.data.local.WorkspaceRepository
import com.example.pdf.LocalPdfRepository
import com.example.viewmodel.WorkspaceAiIndexState
import com.example.viewmodel.WorkspaceViewModel
import com.example.workspace.BookIdentityInput
import com.example.workspace.BookIndexAiService
import com.example.workspace.PageImageIntegrityStatus
import com.example.workspace.PdfBookImageRenderer
import com.example.workspace.SourceSha256MismatchException
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceWorkflowTest {

    private lateinit var context: Context
    private lateinit var database: BookExtractionDatabase
    private lateinit var repository: WorkspaceRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        database = Room.inMemoryDatabaseBuilder(
            context,
            BookExtractionDatabase::class.java
        )
            .allowMainThreadQueries()
            .build()

        val testRenderer = PdfBookImageRenderer(
            pdfConverter = { _, uri, _, outputDir, _, onProgress ->
                val pdfCount = File(uri.path!!).let { file ->
                    PDDocument.load(file).use { it.numberOfPages }
                }
                for (pdfPage in 1..pdfCount) {
                    val outFile = if (pdfPage == 1) {
                        PdfBookImageRenderer.coverFile(outputDir)
                    } else {
                        PdfBookImageRenderer.imageFile(outputDir, pdfPage - 1)
                    }
                    val bmp = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    try {
                        PdfBookImageRenderer.saveBitmapAsPng(bmp, outFile)
                    } finally {
                        bmp.recycle()
                    }
                    onProgress(pdfPage, pdfCount)
                }
                pdfCount
            }
        )
        repository = WorkspaceRepository(database.workspaceDao(), testRenderer)
    }

    @After
    fun tearDown() {
        database.close()
        PdfBookImageRenderer.deleteWorkspaceFiles(context, "G07/2026/ARAB/P01")
        PdfBookImageRenderer.deleteWorkspaceFiles(context, "G07/2026/ARAB/GRAMMAR/P01")
        PdfBookImageRenderer.deleteWorkspaceFiles(context, "G07/2026/SCI/BOTH")
    }

    private fun createSamplePdfFile(name: String, pageCount: Int = 6): File {
        val file = File(context.cacheDir, name)
        PDDocument().use { doc ->
            repeat(pageCount) { doc.addPage(PDPage()) }
            doc.save(file)
        }
        return file
    }

    private suspend fun awaitCondition(timeoutMs: Long = 15_000L, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(15)
            }
        }
    }

    @Test
    fun `registering 6-page PDF produces images cover_png and 1_png to 5_png with zero page rows in Room`() = runTest {
        val pdfFile = createSamplePdfFile("sci_both.pdf", 6)
        val uri = Uri.fromFile(pdfFile)

        val workspace = repository.registerBookWorkspace(
            context = context,
            identityInput = BookIdentityInput(
                gradeKey = "G07",
                editionKey = "2026",
                subjectKey = "SCI",
                componentKey = null,
                partKey = "BOTH"
            ),
            sourceUri = uri,
            sourceDisplayName = pdfFile.name
        )

        assertEquals("G07/2026/SCI/BOTH", workspace.workspacePath)
        assertEquals(BookIndexStatus.UNINDEXED.name, workspace.indexStatus)
        assertEquals(6, workspace.totalPdfPages)
        assertEquals(5, workspace.totalImagePages)

        val imagesDir = PdfBookImageRenderer.workspaceImagesDirectory(context, workspace.workspacePath)
        assertTrue(File(imagesDir, "cover.png").exists())
        assertFalse(File(imagesDir, "0.png").exists())
        (1..5).forEach { imgNum ->
            assertTrue(File(imagesDir, "$imgNum.png").exists())
        }
        assertFalse(File(imagesDir, "6.png").exists())

        val scan = repository.scanWorkspaceImages(context, workspace.workspacePath, workspace.totalImagePages)
        assertEquals(PageImageIntegrityStatus.VALID, scan.coverStatus)
        assertEquals(listOf(1, 2, 3, 4, 5), scan.slots.map { it.imageNumber })
        assertEquals(listOf(2, 3, 4, 5, 6), scan.slots.map { it.sourcePdfPageNumber })
        assertTrue(repository.getUnitsWithLessons(workspace.workspacePath).isEmpty())

        // Verify Room contains NO per-page or cover table
        val sqliteDb = database.openHelper.readableDatabase
        sqliteDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='book_workspace_pages'").use { cursor ->
            assertEquals(0, cursor.count)
        }
    }

    @Test
    fun `missing cover_png does not shift image numbers and missing middle image reports gap without renumbering`() = runTest {
        val pdfFile = createSamplePdfFile("gap_test.pdf", 6)
        val ws = repository.registerBookWorkspace(
            context = context,
            identityInput = BookIdentityInput("G07", "2026", "ARAB", null, "P01"),
            sourceUri = Uri.fromFile(pdfFile),
            sourceDisplayName = pdfFile.name
        )
        val imagesDir = PdfBookImageRenderer.workspaceImagesDirectory(context, ws.workspacePath)

        // 1. Delete cover.png -> 1.png..5.png keep exact imageNumber & sourcePdfPageNumber
        assertTrue(File(imagesDir, "cover.png").delete())
        val scanAfterCoverDelete = repository.scanWorkspaceImages(context, ws.workspacePath, ws.totalImagePages)
        assertEquals(PageImageIntegrityStatus.MISSING, scanAfterCoverDelete.coverStatus)
        assertEquals(listOf(1, 2, 3, 4, 5), scanAfterCoverDelete.slots.map { it.imageNumber })
        assertTrue(scanAfterCoverDelete.slots.all { it.status == PageImageIntegrityStatus.VALID })
        assertFalse(scanAfterCoverDelete.hasSequenceGaps)

        // 2. Delete middle image 2.png -> reports gap at 2 without renumbering 3.png..5.png; corrupt 4.png
        assertTrue(File(imagesDir, "2.png").delete())
        File(imagesDir, "4.png").writeText("corrupted_bytes")
        val scanWithGap = repository.scanWorkspaceImages(context, ws.workspacePath, ws.totalImagePages)
        assertTrue(scanWithGap.hasSequenceGaps)
        assertEquals(listOf(2), scanWithGap.missingImageNumbers)
        assertEquals(listOf(4), scanWithGap.corruptedImageNumbers)

        val statusByNum = scanWithGap.slots.associateBy({ it.imageNumber }, { it.status })
        assertEquals(PageImageIntegrityStatus.VALID, statusByNum[1])
        assertEquals(PageImageIntegrityStatus.MISSING, statusByNum[2])
        assertEquals(PageImageIntegrityStatus.VALID, statusByNum[3])
        assertEquals(PageImageIntegrityStatus.CORRUPTED, statusByNum[4])
        assertEquals(PageImageIntegrityStatus.VALID, statusByNum[5])
    }

    @Test
    fun `adding custom Arabic component to Room catalog allows G07_2026_ARAB_GRAMMAR_P01`() = runTest {
        repository.ensureCatalogSeeded()
        repository.addCustomComponent("MORPH", "الصرف")
        val pdfFile = createSamplePdfFile("arabic_grammar.pdf", 6)

        val ws = repository.registerBookWorkspace(
            context = context,
            identityInput = BookIdentityInput("G07", "2026", "ARAB", "GRAMMAR", "P01"),
            sourceUri = Uri.fromFile(pdfFile),
            sourceDisplayName = pdfFile.name
        )

        assertEquals("G07/2026/ARAB/GRAMMAR/P01", ws.workspacePath)
        assertEquals("GRAMMAR", ws.componentKey)
    }

    @Test
    fun `source sha256 mismatch rejects before rendering images or committing to Room`() = runTest {
        val pdfFile = createSamplePdfFile("sha_mismatch.pdf", 6)
        val badSha = "0".repeat(64)

        var threwMismatch = false
        try {
            repository.registerBookWorkspace(
                context = context,
                identityInput = BookIdentityInput(
                    gradeKey = "G07",
                    editionKey = "2026",
                    subjectKey = "ARAB",
                    componentKey = null,
                    partKey = "P01",
                    expectedSourceSha256 = badSha
                ),
                sourceUri = Uri.fromFile(pdfFile),
                sourceDisplayName = pdfFile.name
            )
        } catch (_: SourceSha256MismatchException) {
            threwMismatch = true
        }

        assertTrue(threwMismatch)
        assertEquals(null, repository.getWorkspace("G07/2026/ARAB/P01"))
        val imagesDir = PdfBookImageRenderer.workspaceImagesDirectory(context, "G07/2026/ARAB/P01")
        assertFalse(imagesDir.exists())
    }

    @Test
    fun `AI indexing sends ONLY selected images, separates printed pages, and links lessons to N_png with PDF N plus 1`() = runBlocking {
        val pdfFile = createSamplePdfFile("ai_index_book.pdf", 6)
        val ws = repository.registerBookWorkspace(
            context = context,
            identityInput = BookIdentityInput("G07", "2026", "ARAB", null, "P01"),
            sourceUri = Uri.fromFile(pdfFile),
            sourceDisplayName = pdfFile.name
        )

        var capturedSelectedImageNums: List<Int> = emptyList()
        var shouldFailAi = true
        val fakeAiService = BookIndexAiService(
            aiJsonGenerator = { _, selectedImages ->
                capturedSelectedImageNums = selectedImages.map { it.first }
                if (shouldFailAi) {
                    throw IllegalStateException("Simulated AI network timeout")
                }
                """
                {
                  "units": [
                    {
                      "title": "الوحدة الأولى: الجملة الاسمية",
                      "lessons": [
                        { "title": "المبتدأ والخبر", "startImagePage": 3, "endImagePage": 4, "printedStartPage": 1, "printedEndPage": 2 },
                        { "title": "كان وأخواتها", "startImagePage": 5, "endImagePage": 5, "printedStartPage": 3, "printedEndPage": 3 }
                      ]
                    }
                  ]
                }
                """.trimIndent()
            }
        )

        val vm = WorkspaceViewModel(
            pdfRepository = LocalPdfRepository(),
            injectedWorkspaceRepository = repository,
            aiIndexService = fakeAiService
        )
        vm.openWorkspace(context, ws.workspacePath)
        awaitCondition { vm.activeWorkspace.value != null && vm.imageScanResult.value?.slots?.size == 5 }

        // 1. Reject zero selected index images
        vm.extractIndexWithAi(context)
        awaitCondition { vm.aiIndexState.value is WorkspaceAiIndexState.Error }
        assertTrue(vm.aiIndexState.value is WorkspaceAiIndexState.Error)

        // 2. Select index images 1 and 2 (PDF pages 2 and 3); simulate AI failure -> no deterministic fallback, book intact
        vm.toggleIndexImageSelection(1)
        vm.toggleIndexImageSelection(2)
        vm.extractIndexWithAi(context)
        awaitCondition {
            vm.aiIndexState.value is WorkspaceAiIndexState.Error && capturedSelectedImageNums.isNotEmpty()
        }

        assertEquals(listOf(1, 2), capturedSelectedImageNums)
        assertTrue(vm.aiIndexState.value is WorkspaceAiIndexState.Error)
        assertEquals(BookIndexStatus.UNINDEXED.name, repository.getWorkspace(ws.workspacePath)?.indexStatus)
        assertTrue(repository.getUnitsWithLessons(ws.workspacePath).isEmpty())

        // 3. AI succeeds -> creates in-memory draft ONLY, nothing committed until reviewed & approved
        shouldFailAi = false
        vm.extractIndexWithAi(context)
        awaitCondition { vm.aiIndexState.value is WorkspaceAiIndexState.DraftReady }

        val draftState = vm.aiIndexState.value as? WorkspaceAiIndexState.DraftReady
        assertNotNull(draftState)
        assertFalse(draftState!!.draft.isUserReviewed)
        assertTrue(repository.getUnitsWithLessons(ws.workspacePath).isEmpty())

        vm.approveDraft(context)
        delay(50)
        assertTrue(repository.getUnitsWithLessons(ws.workspacePath).isEmpty())

        // 4. Confirm review and approve -> commits units, lessons, and links 3.png, 4.png, 5.png (PDF 4, 5, 6)
        vm.setDraftUserReviewed(true)
        vm.approveDraft(context)
        awaitCondition { vm.aiIndexState.value is WorkspaceAiIndexState.Approved }

        assertEquals(BookIndexStatus.APPROVED.name, repository.getWorkspace(ws.workspacePath)?.indexStatus)

        val savedUnits = repository.getUnitsWithLessons(ws.workspacePath)
        assertEquals(1, savedUnits.size)
        assertEquals(2, savedUnits[0].lessons.size)

        val lesson1 = savedUnits[0].lessons[0]
        assertEquals(3, lesson1.lesson.startImagePage)
        assertEquals(4, lesson1.lesson.endImagePage)
        assertEquals(1, lesson1.lesson.printedStartPage)
        assertEquals(2, lesson1.lesson.printedEndPage)
        assertEquals(listOf(3, 4), lesson1.pageLinks.map { it.imageNumber }.sorted())
        assertEquals(listOf(4, 5), lesson1.pageLinks.map { it.sourcePdfPageNumber }.sorted())
        assertTrue(lesson1.pageLinks.all { File(it.imagePath).name == "${it.imageNumber}.png" && File(it.imagePath).exists() })

        val lesson2 = savedUnits[0].lessons[1]
        assertEquals(listOf(5), lesson2.pageLinks.map { it.imageNumber })
        assertEquals(listOf(6), lesson2.pageLinks.map { it.sourcePdfPageNumber })

        vm.closeWorkspace()
    }

    @Test
    fun `Room MIGRATION_1_2 and MIGRATION_2_3 drop per-page table while preserving existing extraction data`() {
        val dbName = "migration_v1_v3_test_db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory()
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `book_extraction_jobs` (
                            `uriString` TEXT NOT NULL,
                            `displayName` TEXT NOT NULL,
                            `sizeBytes` INTEGER NOT NULL,
                            `totalPages` INTEGER NOT NULL,
                            `modeName` TEXT NOT NULL,
                            `batchSize` INTEGER NOT NULL,
                            `status` TEXT NOT NULL,
                            `completedPages` INTEGER NOT NULL,
                            `failedPages` INTEGER NOT NULL,
                            `lastError` TEXT,
                            `createdAt` INTEGER NOT NULL,
                            `updatedAt` INTEGER NOT NULL,
                            PRIMARY KEY(`uriString`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `extracted_pages` (
                            `jobUri` TEXT NOT NULL,
                            `pageNumber` INTEGER NOT NULL,
                            `status` TEXT NOT NULL,
                            `extractedText` TEXT NOT NULL,
                            `isEmptyPage` INTEGER NOT NULL,
                            `errorMessage` TEXT,
                            `updatedAt` INTEGER NOT NULL,
                            PRIMARY KEY(`jobUri`, `pageNumber`),
                            FOREIGN KEY(`jobUri`) REFERENCES `book_extraction_jobs`(`uriString`) ON DELETE CASCADE
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_extracted_pages_jobUri` ON `extracted_pages` (`jobUri`)"
                    )
                    db.execSQL(
                        """
                        INSERT INTO book_extraction_jobs VALUES (
                            'content://v1/book.pdf', 'كتاب_قديم.pdf', 1024, 10, 'EXTRACT_TEXT', 4,
                            'COMPLETED', 10, 0, NULL, 1000, 2000
                        )
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val sqliteDb = helper.create(config).writableDatabase
        sqliteDb.close()

        val migratedRoomDb = Room.databaseBuilder(context, BookExtractionDatabase::class.java, dbName)
            .addMigrations(BookExtractionDatabase.MIGRATION_1_2, BookExtractionDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        runBlocking {
            val preservedJob = migratedRoomDb.bookExtractionDao().getJob("content://v1/book.pdf")
            assertNotNull(preservedJob)
            assertEquals("كتاب_قديم.pdf", preservedJob?.displayName)

            val wsRepo = WorkspaceRepository(migratedRoomDb.workspaceDao())
            wsRepo.ensureCatalogSeeded()
            assertTrue(migratedRoomDb.workspaceDao().getActiveSubjects().isNotEmpty())
        }
        migratedRoomDb.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun `duplicate identity rejects overwrite unless allowReplace is true and source PDF is deleted ONLY after success`() = runTest {
        val firstPdf = createSamplePdfFile("first_book.pdf", 4)
        val identity = BookIdentityInput("G07", "2026", "ARAB", null, "P01")

        // 1. Register first book without deleting source
        val firstOutcome = repository.registerBookWorkspaceWithOutcome(
            context = context,
            identityInput = identity,
            sourceUri = Uri.fromFile(firstPdf),
            sourceDisplayName = firstPdf.name,
            allowReplace = false,
            deleteSourceOnSuccess = false
        )
        assertFalse(firstOutcome.sourcePdfDeleted)
        assertTrue(firstPdf.exists())

        // 2. Duplicate registration with bad SHA & deleteSourceOnSuccess=true -> rejects duplicate AND never deletes PDF
        val secondPdf = createSamplePdfFile("duplicate_book.pdf", 4)
        var threwDuplicate = false
        try {
            repository.registerBookWorkspaceWithOutcome(
                context = context,
                identityInput = identity,
                sourceUri = Uri.fromFile(secondPdf),
                sourceDisplayName = secondPdf.name,
                allowReplace = false,
                deleteSourceOnSuccess = true
            )
        } catch (_: com.example.data.local.DuplicateWorkspaceException) {
            threwDuplicate = true
        }
        assertTrue(threwDuplicate)
        assertTrue(secondPdf.exists())

        // 3. Explicit replace with deleteSourceOnSuccess=true -> succeeds and deletes source PDF after Room commit
        val replaceOutcome = repository.registerBookWorkspaceWithOutcome(
            context = context,
            identityInput = identity,
            sourceUri = Uri.fromFile(secondPdf),
            sourceDisplayName = secondPdf.name,
            allowReplace = true,
            deleteSourceOnSuccess = true
        )
        assertTrue(replaceOutcome.sourcePdfDeleted)
        assertFalse(secondPdf.exists())
        assertEquals(3, replaceOutcome.workspace.totalImagePages)
    }

    @Test
    fun `contiguous index range rejects cover and lesson study summarizes ONLY linked lesson images`() = runBlocking {
        val pdfFile = createSamplePdfFile("study_book.pdf", 5)
        val ws = repository.registerBookWorkspace(
            context = context,
            identityInput = BookIdentityInput("G07", "2026", "ARAB", null, "P01"),
            sourceUri = Uri.fromFile(pdfFile),
            sourceDisplayName = pdfFile.name
        )

        var capturedLessonImages: List<Int> = emptyList()
        val aiService = BookIndexAiService(
            aiJsonGenerator = { _, _ ->
                """
                {
                  "units": [
                    {
                      "title": "الوحدة الأولى",
                      "lessons": [
                        { "title": "الدرس الأول", "startImagePage": 2, "endImagePage": 4, "printedStartPage": 1, "printedEndPage": 3 }
                      ]
                    }
                  ]
                }
                """.trimIndent()
            },
            lessonAiGenerator = { _, imgs ->
                capturedLessonImages = imgs.map { it.first }
                "ملخص الدرس الأول: يغطي المفهوم الأساسي."
            }
        )

        val vm = WorkspaceViewModel(
            pdfRepository = LocalPdfRepository(),
            injectedWorkspaceRepository = repository,
            aiIndexService = aiService
        )
        vm.openWorkspace(context, ws.workspacePath)
        awaitCondition { vm.activeWorkspace.value != null && vm.imageScanResult.value?.slots?.size == 4 }

        // Reject cover (0) in contiguous range
        vm.selectIndexImageRange(0, 2)
        assertTrue(vm.aiIndexState.value is WorkspaceAiIndexState.Error)

        // Valid contiguous range 1..2
        vm.selectIndexImageRange(1, 2)
        assertEquals(setOf(1, 2), vm.selectedIndexImagePages.value)

        vm.extractIndexWithAi(context)
        awaitCondition { vm.aiIndexState.value is WorkspaceAiIndexState.DraftReady }
        vm.setDraftUserReviewed(true)
        vm.approveDraft(context)
        awaitCondition { vm.aiIndexState.value is WorkspaceAiIndexState.Approved && vm.unitsWithLessons.value.isNotEmpty() }

        val lesson = vm.unitsWithLessons.value.first().lessons.first().lesson
        vm.inspectLessonPages(context, lesson.id, lesson.title)
        awaitCondition { vm.lessonLinkedPages.value.size == 3 }

        vm.summarizeSelectedLesson()
        awaitCondition { vm.lessonStudyState.value is com.example.viewmodel.LessonStudyUiState.Ready }
        val ready = vm.lessonStudyState.value as com.example.viewmodel.LessonStudyUiState.Ready
        assertEquals(listOf(2, 3, 4), capturedLessonImages)
        assertTrue(ready.summary.contains("ملخص الدرس الأول"))
        vm.closeWorkspace()
    }
}
