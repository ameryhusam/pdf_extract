package com.example

import com.example.workspace.BookIdentityInput
import com.example.workspace.BookIndexIntakeDraft
import com.example.workspace.BookIndexLessonDraft
import com.example.workspace.BookIndexUnitDraft
import com.example.workspace.BookMetadataMapper
import com.example.workspace.PdfBookImageRenderer
import com.example.workspace.WorkspacePathContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceModelsAndCatalogTest {

    private val defaultSubjectKeys = BookMetadataMapper.defaultSubjects.map { it.key }.toSet()
    private val defaultComponentKeys = BookMetadataMapper.defaultComponents.map { it.key }.toSet()

    @Test
    fun `canonical paths build 4 segments when component is omitted and 5 segments when provided`() {
        val arabWithoutComponent = BookIdentityInput(
            gradeKey = "g07",
            editionKey = "2026",
            subjectKey = "arab",
            componentKey = null,
            partKey = "p01"
        )
        assertEquals("G07/2026/ARAB/P01", WorkspacePathContract.buildPath(arabWithoutComponent))

        val engCourse = BookIdentityInput(
            gradeKey = "G07",
            editionKey = "2026",
            subjectKey = "ENG",
            componentKey = "COURSE",
            partKey = "P01"
        )
        assertEquals("G07/2026/ENG/COURSE/P01", WorkspacePathContract.buildPath(engCourse))

        val arabGrammar = BookIdentityInput(
            gradeKey = "G07",
            editionKey = "2026",
            subjectKey = "ARAB",
            componentKey = "GRAMMAR",
            partKey = "P01"
        )
        assertEquals("G07/2026/ARAB/GRAMMAR/P01", WorkspacePathContract.buildPath(arabGrammar))

        val socGeo = BookIdentityInput(
            gradeKey = "G08",
            editionKey = "2026",
            subjectKey = "SOC",
            componentKey = "GEO",
            partKey = "BOTH"
        )
        assertEquals("G08/2026/SOC/GEO/BOTH", WorkspacePathContract.buildPath(socGeo))
    }

    @Test
    fun `parsePath handles both 4 and 5 segment canonical paths`() {
        val four = WorkspacePathContract.parsePath("G07/2026/ARAB/P01")!!
        assertEquals("G07", four.gradeKey)
        assertEquals("2026", four.editionKey)
        assertEquals("ARAB", four.subjectKey)
        assertNull(four.componentKey)
        assertEquals("P01", four.partKey)

        val five = WorkspacePathContract.parsePath("G07/2026/ARAB/GRAMMAR/P01")!!
        assertEquals("GRAMMAR", five.componentKey)
        assertEquals("ARAB", five.subjectKey)
    }

    @Test
    fun `components are optional for all subjects and have no hardcoded subject lock-in`() {
        assertTrue(
            WorkspacePathContract.isValidBookIdentity(
                BookIdentityInput("G07", "2026", "ARAB", null, "P01"),
                defaultSubjectKeys,
                defaultComponentKeys
            )
        )
        assertTrue(
            WorkspacePathContract.isValidBookIdentity(
                BookIdentityInput("G07", "2026", "ARAB", "GRAMMAR", "P01"),
                defaultSubjectKeys,
                defaultComponentKeys
            )
        )
        assertTrue(
            WorkspacePathContract.isValidBookIdentity(
                BookIdentityInput("G07", "2026", "ARAB", "READING", "P01"),
                defaultSubjectKeys,
                defaultComponentKeys
            )
        )
        assertTrue(
            WorkspacePathContract.isValidBookIdentity(
                BookIdentityInput("G07", "2026", "ARAB", "WORKBOOK", "P01"),
                defaultSubjectKeys,
                defaultComponentKeys
            )
        )
        assertFalse(
            WorkspacePathContract.isValidBookIdentity(
                BookIdentityInput("G07", "2026", "ARAB", "UNLISTED_COMP", "P01"),
                defaultSubjectKeys,
                defaultComponentKeys
            )
        )
    }

    @Test
    fun `image naming contract maps cover to PDF page 1 and N_png to PDF page N plus 1`() {
        assertEquals("cover.png", PdfBookImageRenderer.COVER_FILE_NAME)
        assertNull(PdfBookImageRenderer.pdfPageToImageNumber(1))
        assertEquals(1, PdfBookImageRenderer.pdfPageToImageNumber(2))
        assertEquals(2, PdfBookImageRenderer.pdfPageToImageNumber(3))
        assertEquals("1.png", PdfBookImageRenderer.imageFileName(1))
        assertEquals("3.png", PdfBookImageRenderer.imageFileName(3))
        assertEquals(2, PdfBookImageRenderer.imageNumberToPdfPage(1))
        assertEquals(4, PdfBookImageRenderer.imageNumberToPdfPage(3))
    }

    @Test
    fun `index draft validation applies to approval only and separates image pages from printed pages`() {
        val validDraft = BookIndexIntakeDraft(
            workspacePath = "G07/2026/ARAB/P01",
            totalImagePages = 20,
            selectedIndexImagePages = listOf(2, 3),
            units = listOf(
                BookIndexUnitDraft(
                    id = "u1",
                    title = "الوحدة الأولى",
                    lessons = listOf(
                        BookIndexLessonDraft(
                            id = "l1",
                            title = "الدرس الأول",
                            startImagePage = 4,
                            endImagePage = 10,
                            printedStartPage = 1,
                            printedEndPage = 7
                        )
                    )
                )
            ),
            isUserReviewed = true
        )
        assertTrue(validDraft.isValidForApproval())

        val unconfirmed = validDraft.copy(isUserReviewed = false)
        assertFalse(unconfirmed.isValidForApproval())

        val outOfBounds = validDraft.copy(
            units = listOf(
                BookIndexUnitDraft(
                    id = "u1",
                    title = "الوحدة الأولى",
                    lessons = listOf(BookIndexLessonDraft("l1", "درس", 15, 25))
                )
            )
        )
        assertFalse(outOfBounds.isValidForApproval())

        val invalidPrintedRange = validDraft.copy(
            units = listOf(
                BookIndexUnitDraft(
                    id = "u1",
                    title = "الوحدة الأولى",
                    lessons = listOf(
                        BookIndexLessonDraft("l1", "درس", 4, 8, printedStartPage = 12, printedEndPage = 5)
                    )
                )
            )
        )
        assertFalse(invalidPrintedRange.isValidForApproval())

        val coverInIndex = validDraft.copy(selectedIndexImagePages = listOf(0, 1))
        assertFalse(coverInIndex.isValidForApproval())
        assertTrue(coverInIndex.validationErrors().any { it.contains("cover.png") })

        val coverInLesson = validDraft.copy(
            units = listOf(
                BookIndexUnitDraft(
                    id = "u1",
                    title = "الوحدة الأولى",
                    lessons = listOf(BookIndexLessonDraft("l1", "درس", 0, 3))
                )
            )
        )
        assertFalse(coverInLesson.isValidForApproval())
        assertTrue(coverInLesson.validationErrors().any { it.contains("cover.png") })
    }
}
