package com.yuu18id.mangatranslator.ui.reader

import com.yuu18id.mangatranslator.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderViewModelTest {

    @Test
    fun parseHistoryIdsArg_parsesSingleAndCommaSeparatedChapterIdsCleanly() {
        assertEquals(listOf(42L), ReaderViewModel.parseHistoryIdsArg("42"))
        assertEquals(listOf(10L, 11L, 12L), ReaderViewModel.parseHistoryIdsArg("10, 11,12"))
        assertEquals(listOf(5L), ReaderViewModel.parseHistoryIdsArg("0,-2,abc,5"))
        assertTrue(ReaderViewModel.parseHistoryIdsArg(null).isEmpty())
        assertTrue(ReaderViewModel.parseHistoryIdsArg("").isEmpty())
    }

    @Test
    fun parseHistoryIdsArg_capsExtremelyLongLists() {
        val raw = (1L..(ReaderViewModel.MAX_DEEP_LINK_IDS + 25L)).joinToString(",")
        val parsed = ReaderViewModel.parseHistoryIdsArg(raw)
        assertEquals(ReaderViewModel.MAX_DEEP_LINK_IDS, parsed.size)
        assertEquals(1L, parsed.first())
        assertEquals(ReaderViewModel.MAX_DEEP_LINK_IDS.toLong(), parsed.last())
    }

    @Test
    fun readerRoute_omitsDefaultArgsAndEncodesOptionalFlagsCleanly() {
        assertEquals("reader/10,11,12", Screen.Reader.createRoute("10,11,12"))
        assertEquals("reader/10,11,12", Screen.Reader.createRoute("10,11,12", 0))
        assertEquals("reader/10,11,12", Screen.Reader.createRoute("10,11,12", -3))
        assertEquals("reader/10,11,12?initialPage=4", Screen.Reader.createRoute("10,11,12", 4))
        assertEquals(
            "reader/10,11,12?returnToGallery=true",
            Screen.Reader.createRoute("10,11,12", returnToGallery = true)
        )
        assertEquals(
            "reader/10,11,12?initialPage=2&returnToGallery=true",
            Screen.Reader.createRoute("10,11,12", initialPage = 2, returnToGallery = true)
        )
    }
}
