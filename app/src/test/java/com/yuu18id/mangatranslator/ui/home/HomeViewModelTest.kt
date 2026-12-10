package com.yuu18id.mangatranslator.ui.home

import com.yuu18id.mangatranslator.domain.model.BatchPageItem
import com.yuu18id.mangatranslator.domain.model.BatchPageStatus
import com.yuu18id.mangatranslator.domain.model.BatchUiState
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeViewModelTest {

    private fun pageHistory(
        id: Long,
        timestamp: Long,
        batchId: String? = null,
        pageIndex: Int = 0
    ) = TranslationHistoryItem(
        id = id,
        thumbnailPath = "/orig_$id.webp",
        resultPath = "/trans_$id.webp",
        sourceLang = Language.JPN,
        targetLang = Language.ENG,
        translatorType = TranslatorType.GEMINI,
        textBlockCount = 3,
        timestamp = timestamp,
        processingTimeMs = 800L,
        batchId = batchId,
        batchName = if (batchId != null) "Chapter 1" else null,
        pageIndex = pageIndex
    )

    @Test
    fun buildUiState_groupsBatchIntoOneRecentCardSoPreviousSingleTranslationsRemainVisible() {
        val batch12 = (0 until 12).map { idx ->
            pageHistory(id = 100L + idx, timestamp = 5000L + idx, batchId = "ch_1", pageIndex = idx)
        }.reversed()
        val olderSingles = listOf(
            pageHistory(id = 1L, timestamp = 3000L),
            pageHistory(id = 2L, timestamp = 2000L),
            pageHistory(id = 3L, timestamp = 1000L)
        )

        val state = HomeViewModel.buildUiState(
            history = batch12 + olderSingles,
            config = TranslationConfig(),
            batchState = BatchUiState()
        )

        assertEquals(4, state.recentTranslations.size)
        val first = state.recentTranslations.first()
        assertTrue("First card must be grouped batch Album", first is TranslationHistoryGroup.Album)
        assertEquals(12, (first as TranslationHistoryGroup.Album).pageCount)
        assertTrue(state.recentTranslations[1] is TranslationHistoryGroup.Single)
        assertTrue(state.recentTranslations[2] is TranslationHistoryGroup.Single)
        assertTrue(state.recentTranslations[3] is TranslationHistoryGroup.Single)
    }

    @Test
    fun buildUiState_showsActiveBatchSummaryOnlyWhileBatchIsProcessing() {
        val samplePages = listOf(
            BatchPageItem("a", "u1", "1.jpg", 1, BatchPageStatus.COMPLETED),
            BatchPageItem("b", "u2", "2.jpg", 2, BatchPageStatus.PROCESSING)
        )

        val running = HomeViewModel.buildUiState(
            history = emptyList(),
            config = TranslationConfig(),
            batchState = BatchUiState(pages = samplePages, isProcessing = true, completedCount = 1)
        )
        assertNotNull(running.activeBatch)
        assertEquals(1, running.activeBatch?.completedCount)
        assertEquals(2, running.activeBatch?.totalCount)

        val finished = HomeViewModel.buildUiState(
            history = emptyList(),
            config = TranslationConfig(),
            batchState = BatchUiState(
                pages = samplePages.map { it.copy(status = BatchPageStatus.COMPLETED) },
                isProcessing = false,
                completedCount = 2
            )
        )
        assertNull("Completed batch must not display running progress badge at Home", finished.activeBatch)
    }
}
