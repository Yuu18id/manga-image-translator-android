package com.yuu18id.mangatranslator.ui.reader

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
}
