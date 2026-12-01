package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BookExtractionDatabase
import com.example.data.local.WorkspaceRepository
import com.example.pdf.LocalPdfRepository
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.WorkspaceViewModel
import com.example.workspace.BookIdentityInput
import com.example.workspace.BookIndexAiService
import com.example.workspace.PdfBookImageRenderer
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: BookExtractionDatabase
    private lateinit var repository: WorkspaceRepository
    private val viewModelStore = ViewModelStore()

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
            pdfConverter = { _, uri, _, outputDir, _, _ ->
                val pdfCount = File(uri.path!!).let { file ->
                    PDDocument.load(file).use { it.numberOfPages }
                }
                for (pdfPage in 1..pdfCount) {
                    val outFile = if (pdfPage == 1) {
                        PdfBookImageRenderer.coverFile(outputDir)
                    } else {
                        PdfBookImageRenderer.imageFile(outputDir, pdfPage - 1)
                    }
                    val bmp = Bitmap.createBitmap(100, 140, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    try {
                        PdfBookImageRenderer.saveBitmapAsPng(bmp, outFile)
                    } finally {
                        bmp.recycle()
                    }
                }
                pdfCount
            }
        )
        repository = WorkspaceRepository(database.workspaceDao(), testRenderer)
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        database.close()
        PdfBookImageRenderer.deleteWorkspaceFiles(context, "G07/2026/ARAB/P01")
    }

    private fun createVm(aiService: BookIndexAiService = BookIndexAiService()): WorkspaceViewModel {
        val factory = viewModelFactory {
            initializer {
                WorkspaceViewModel(
                    pdfRepository = LocalPdfRepository(),
                    injectedWorkspaceRepository = repository,
                    aiIndexService = aiService
                )
            }
        }
        return ViewModelProvider(viewModelStore, factory)[WorkspaceViewModel::class.java]
    }

    @Test
    fun `workspace identity card updates canonical path when optional component is selected or cleared`() {
        val vm = createVm()

        composeTestRule.setContent {
            MyApplicationTheme {
                WorkspaceScreen(workspaceViewModel = vm)
            }
        }
        composeTestRule.waitUntil(3_000) {
            composeTestRule.onAllNodesWithTag("component_chip_GRAMMAR").fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("workspace_path_preview")
            .assertTextEquals("G07/2026/ARAB/P01")

        composeTestRule.onNodeWithTag("component_chip_GRAMMAR").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_path_preview")
            .assertTextEquals("G07/2026/ARAB/GRAMMAR/P01")

        composeTestRule.onNodeWithTag("component_chip_NONE").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_path_preview")
            .assertTextEquals("G07/2026/ARAB/P01")
    }

    @Test
    fun `workspace detail screen renders cover independently, selects N_png index, reviews AI draft and approves`() {
        runBlocking {
            val pdfFile = File(context.cacheDir, "ui_workspace_book.pdf")
            PDDocument().use { doc ->
                repeat(5) { doc.addPage(PDPage()) } // 1 cover.png + 4 content images (1.png..4.png)
                doc.save(pdfFile)
            }
            repository.registerBookWorkspace(
                context = context,
                identityInput = BookIdentityInput("G07", "2026", "ARAB", null, "P01"),
                sourceUri = Uri.fromFile(pdfFile),
                sourceDisplayName = pdfFile.name
            )
        }

        val aiService = BookIndexAiService(
            aiJsonGenerator = { _, _ ->
                """
                {
                  "units": [
                    {
                      "title": "الوحدة الأولى",
                      "lessons": [
                        { "title": "الدرس الأول", "startImagePage": 3, "endImagePage": 4, "printedStartPage": 1, "printedEndPage": 2 }
                      ]
                    }
                  ]
                }
                """.trimIndent()
            },
            lessonAiGenerator = { _, _ -> "ملخص الدرس الأول من الصور المرتبطة" }
        )

        val vm = createVm(aiService)

        composeTestRule.setContent {
            MyApplicationTheme {
                WorkspaceScreen(workspaceViewModel = vm)
            }
        }
        composeTestRule.waitUntil(3_000) {
            composeTestRule.onAllNodesWithTag("open_workspace_G07/2026/ARAB/P01")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("open_workspace_G07/2026/ARAB/P01")
            .performScrollTo()
            .performClick()

        composeTestRule.waitUntil(3_000) {
            composeTestRule.onAllNodesWithTag("workspace_cover_card").fetchSemanticsNodes().isNotEmpty() &&
                composeTestRule.onAllNodesWithTag("viewer_page_chip_2").fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("viewer_page_chip_2").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("toggle_index_page_checkbox").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("extract_ai_index_button").performScrollTo().performClick()

        composeTestRule.waitUntil(3_000) {
            composeTestRule.onAllNodesWithTag("workspace_draft_editor_card")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("workspace_approve_index_button")
            .performScrollTo()
            .assertIsNotEnabled()

        composeTestRule.onNodeWithTag("workspace_draft_confirm_checkbox").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_approve_index_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        composeTestRule.waitUntil(3_000) {
            composeTestRule.onAllNodesWithTag("workspace_approved_units_card")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("workspace_approved_units_card").performScrollTo().assertExists()

        val lessonId = vm.unitsWithLessons.value.first().lessons.first().lesson.id
        composeTestRule.onNodeWithTag("approved_lesson_$lessonId").performScrollTo().performClick()
        composeTestRule.waitUntil(3_000) {
            composeTestRule.onAllNodesWithTag("summarize_lesson_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("summarize_lesson_button").performScrollTo().performClick()
        composeTestRule.waitUntil(3_000) {
            composeTestRule.onAllNodesWithTag("lesson_study_summary_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("lesson_study_summary_card").performScrollTo().assertExists()
    }
}
