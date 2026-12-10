package com.yuu18id.mangatranslator.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationHistoryGroupTest {

    private fun item(
        id: Long,
        timestamp: Long,
        batchId: String? = null,
        batchName: String? = null,
        pageIndex: Int = 0,
        thumbnailPath: String = "/orig_$id.webp",
        resultPath: String = "/trans_$id.webp"
    ) = TranslationHistoryItem(
        id = id,
        thumbnailPath = thumbnailPath,
        resultPath = resultPath,
        sourceLang = Language.JPN,
        targetLang = Language.ENG,
        translatorType = TranslatorType.OPENAI,
        textBlockCount = 4,
        timestamp = timestamp,
        processingTimeMs = 1000L,
        batchId = batchId,
        batchName = batchName,
        pageIndex = pageIndex
    )

    @Test
    fun groupHistoryItems_groupsMultiPageBatchIntoAlbumAndSortsNewestFirst() {
        val raw = listOf(
            // Batch finished pageIndex 1 at 2000L and pageIndex 0 at 1500L (DAO order: newest first)
            item(id = 11, timestamp = 2000L, batchId = "b1", batchName = "Chapter 10", pageIndex = 1),
            item(id = 12, timestamp = 3000L, batchId = null), // newer single translation
            item(id = 10, timestamp = 1500L, batchId = "b1", batchName = "Chapter 10", pageIndex = 0),
            item(id = 5, timestamp = 500L, batchId = null) // older single translation
        )

        val grouped = TranslationHistoryGroup.groupHistoryItems(raw)

        assertEquals(3, grouped.size)
        assertTrue(grouped[0] is TranslationHistoryGroup.Single)
        assertEquals(12L, (grouped[0] as TranslationHistoryGroup.Single).item.id)

        assertTrue(grouped[1] is TranslationHistoryGroup.Album)
        val album = grouped[1] as TranslationHistoryGroup.Album
        assertEquals("b1", album.batchId)
        assertEquals("Chapter 10", album.title)
        assertEquals(2, album.pageCount)
        assertEquals(listOf(10L, 11L), album.allIds)
        assertEquals("/trans_10.webp", album.coverPath)
        assertEquals(2000L, album.timestamp)

        assertTrue(grouped[2] is TranslationHistoryGroup.Single)
        assertEquals(5L, (grouped[2] as TranslationHistoryGroup.Single).item.id)
    }

    @Test
    fun groupHistoryItems_prefersTranslatedCoverPathWithOriginalFallbackAndSinglesLeftover() {
        val raw = listOf(
            item(id = 1, timestamp = 100L, thumbnailPath = "/orig_1.webp", resultPath = "/trans_1.webp"),
            item(id = 2, timestamp = 200L, thumbnailPath = "/orig_2.webp", resultPath = ""),
            // Batch where only 1 page remains -> collapses cleanly to Single instead of 1-page Album
            item(id = 3, timestamp = 300L, batchId = "b_single", batchName = "Lone Page", pageIndex = 0)
        )

        val grouped = TranslationHistoryGroup.groupHistoryItems(raw)

        assertEquals(3, grouped.size)
        assertTrue(grouped[0] is TranslationHistoryGroup.Single)
        assertEquals("/trans_3.webp", grouped[0].coverPath)
        assertEquals("/orig_2.webp", grouped[1].coverPath)
        assertEquals("/trans_1.webp", grouped[2].coverPath)
    }
}
