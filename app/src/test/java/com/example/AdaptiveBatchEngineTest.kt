package com.example

import com.example.pdf.AdaptiveBatchSizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdaptiveBatchEngineTest {

    @Test
    fun `resolveProfile selects batch size and width according to heap and lowRam flags`() {
        val lowRamProfile = AdaptiveBatchSizer.resolveProfile(maxHeapMb = 512L, isLowRamDevice = true)
        assertEquals(2, lowRamProfile.batchSize)
        assertEquals(1080, lowRamProfile.targetWidth)

        val smallHeapProfile = AdaptiveBatchSizer.resolveProfile(maxHeapMb = 96L, isLowRamDevice = false)
        assertEquals(2, smallHeapProfile.batchSize)

        val midHeapProfile = AdaptiveBatchSizer.resolveProfile(maxHeapMb = 192L, isLowRamDevice = false)
        assertEquals(3, midHeapProfile.batchSize)
        assertEquals(1280, midHeapProfile.targetWidth)

        val highHeapProfile = AdaptiveBatchSizer.resolveProfile(maxHeapMb = 512L, isLowRamDevice = false)
        assertEquals(4, highHeapProfile.batchSize)
        assertEquals(1440, highHeapProfile.targetWidth)
    }

    @Test
    fun `parseBatchExtractionJson parses valid pages detects missing and filters out-of-range`() {
        val json = """
            {
              "pages": [
                {"pageNumber": 10, "text": "النص العاشر بالتشكيل", "isEmpty": false},
                {"pageNumber": 11, "text": "", "isEmpty": true},
                {"pageNumber": 99, "text": "صفحة دخيلة", "isEmpty": false}
              ]
            }
        """.trimIndent()

        val parsed = AdaptiveBatchSizer.parseBatchExtractionJson(
            jsonString = json,
            expectedPageNumbers = listOf(10, 11, 12)
        )

        assertEquals(2, parsed.parsedPages.size)
        assertEquals(10, parsed.parsedPages[0].pageNumber)
        assertEquals("النص العاشر بالتشكيل", parsed.parsedPages[0].text)
        assertFalse(parsed.parsedPages[0].isEmpty)

        assertEquals(11, parsed.parsedPages[1].pageNumber)
        assertTrue(parsed.parsedPages[1].isEmpty)

        // Page 12 was omitted; page 99 was out of expected range and ignored
        assertEquals(listOf(12), parsed.missingPageNumbers)
    }

    @Test(expected = IllegalStateException::class)
    fun `parseBatchExtractionJson throws when pages array is missing`() {
        AdaptiveBatchSizer.parseBatchExtractionJson(
            jsonString = """{"other": []}""",
            expectedPageNumbers = listOf(1, 2)
        )
    }
}
