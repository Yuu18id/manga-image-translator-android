package com.yuu18id.mangatranslator.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchTranslationManagerTest {

    @Test
    fun testNaturalOrderComparatorSortsNumberedPagesCorrectly() {
        val comparator = BatchTranslationManager.Companion.NaturalOrderComparator<String> { it }
        val pages = listOf(
            "page_10.png",
            "page_1.png",
            "page_2.png",
            "page_20.png",
            "page_100.png",
            "page_3.png"
        )
        val sorted = pages.sortedWith(comparator)
        val expected = listOf(
            "page_1.png",
            "page_2.png",
            "page_3.png",
            "page_10.png",
            "page_20.png",
            "page_100.png"
        )
        assertEquals("Natural ordering must sort numeric page suffixes in numerical order", expected, sorted)
    }

    @Test
    fun testNaturalOrderComparatorHandlesChapterAndPagePrefixes() {
        val comparator = BatchTranslationManager.Companion.NaturalOrderComparator<String> { it }
        val pages = listOf(
            "ch2_p1.jpg",
            "ch1_p10.jpg",
            "ch1_p2.jpg",
            "ch1_p1.jpg",
            "ch2_p10.jpg"
        )
        val sorted = pages.sortedWith(comparator)
        val expected = listOf(
            "ch1_p1.jpg",
            "ch1_p2.jpg",
            "ch1_p10.jpg",
            "ch2_p1.jpg",
            "ch2_p10.jpg"
        )
        assertEquals(expected, sorted)
    }

    @Test
    fun testNaturalOrderComparatorIsCaseInsensitive() {
        val comparator = BatchTranslationManager.Companion.NaturalOrderComparator<String> { it }
        val pages = listOf("page_2.png", "Page_1.png", "PAGE_10.png")
        val sorted = pages.sortedWith(comparator)
        assertEquals(listOf("Page_1.png", "page_2.png", "PAGE_10.png"), sorted)
    }

    @Test
    fun testComputeBatchSuccessWhenAllPagesComplete() {
        val isSuccess = BatchTranslationManager.Companion.computeBatchSuccess(
            finalCompleted = 10,
            finalFailed = 0,
            total = 10,
            isCancelled = false
        )
        assertTrue("Batch with all 10 pages completed and 0 failures must succeed", isSuccess)
    }

    @Test
    fun testComputeBatchSuccessReturnsFalseWhenCancelledWithPartialProgress() {
        // Finding REV-01 regression test:
        // A cancelled batch with 2 completed pages and 0 failed pages must NOT be marked successful
        val isSuccess = BatchTranslationManager.Companion.computeBatchSuccess(
            finalCompleted = 2,
            finalFailed = 0,
            total = 10,
            isCancelled = true
        )
        org.junit.Assert.assertFalse("Cancelled batch must not be marked successful even if partial pages succeeded", isSuccess)
    }

    @Test
    fun testComputeBatchSuccessReturnsFalseWhenPagesFailed() {
        val isSuccess = BatchTranslationManager.Companion.computeBatchSuccess(
            finalCompleted = 8,
            finalFailed = 2,
            total = 10,
            isCancelled = false
        )
        org.junit.Assert.assertFalse("Batch with failed pages must not be marked successful", isSuccess)
    }

    @Test
    fun testComputeBatchSuccessReturnsFalseWhenIncomplete() {
        val isSuccess = BatchTranslationManager.Companion.computeBatchSuccess(
            finalCompleted = 5,
            finalFailed = 0,
            total = 10,
            isCancelled = false
        )
        org.junit.Assert.assertFalse("Incomplete batch (5/10) must not be marked successful", isSuccess)
    }

    @Test
    fun testComputeBatchSuccessSinglePageRetrySuccessAndCancellation() {
        val success = BatchTranslationManager.Companion.computeBatchSuccess(
            finalCompleted = 1,
            finalFailed = 0,
            total = 10,
            isCancelled = false,
            singlePageIndex = 3,
            singlePageStatus = com.yuu18id.mangatranslator.domain.model.BatchPageStatus.COMPLETED
        )
        assertTrue("Single page retry that completed must be marked successful", success)

        val cancelled = BatchTranslationManager.Companion.computeBatchSuccess(
            finalCompleted = 0,
            finalFailed = 0,
            total = 10,
            isCancelled = true,
            singlePageIndex = 3,
            singlePageStatus = com.yuu18id.mangatranslator.domain.model.BatchPageStatus.CANCELLED
        )
        org.junit.Assert.assertFalse("Cancelled single page retry must not be marked successful", cancelled)
    }

    @Test
    fun testResolveStopSuccessUsesLastRunOutcomeAndHandlesCancelledState() {
        val partialCancelledState = com.yuu18id.mangatranslator.domain.model.BatchUiState(
            pages = listOf(
                com.yuu18id.mangatranslator.domain.model.BatchPageItem("1", "u1", "p1.jpg", 1, com.yuu18id.mangatranslator.domain.model.BatchPageStatus.COMPLETED),
                com.yuu18id.mangatranslator.domain.model.BatchPageItem("2", "u2", "p2.jpg", 2, com.yuu18id.mangatranslator.domain.model.BatchPageStatus.CANCELLED)
            ),
            completedCount = 1,
            failedCount = 0,
            lastRunSucceeded = null
        )
        org.junit.Assert.assertFalse(
            "Service observer must not report success on a cancelled partial batch",
            BatchTranslationService.resolveStopSuccess(partialCancelledState)
        )

        val singlePageRetrySucceededState = partialCancelledState.copy(
            lastRunSucceeded = true
        )
        assertTrue(
            "Explicit lastRunSucceeded from manager must be respected by service observer",
            BatchTranslationService.resolveStopSuccess(singlePageRetrySucceededState)
        )
    }

    @Test
    fun testShouldAutoClearOnExitOnlyWhenIdleAndAllPagesCompleted() {
        val p1Done = com.yuu18id.mangatranslator.domain.model.BatchPageItem(
            "1", "u1", "p1.jpg", 1, com.yuu18id.mangatranslator.domain.model.BatchPageStatus.COMPLETED
        )
        val p2Done = p1Done.copy(id = "2", fileName = "p2.jpg", orderIndex = 2)
        val p2Failed = p2Done.copy(status = com.yuu18id.mangatranslator.domain.model.BatchPageStatus.FAILED)

        org.junit.Assert.assertFalse(
            "Empty batch has nothing to auto-clear",
            BatchTranslationManager.shouldAutoClearOnExit(
                com.yuu18id.mangatranslator.domain.model.BatchUiState()
            )
        )
        org.junit.Assert.assertFalse(
            "Actively running batch must keep state when exiting to Home",
            BatchTranslationManager.shouldAutoClearOnExit(
                com.yuu18id.mangatranslator.domain.model.BatchUiState(
                    pages = listOf(p1Done, p2Done),
                    isProcessing = true,
                    completedCount = 2
                )
            )
        )
        org.junit.Assert.assertFalse(
            "Batch with failed/pending pages must stay queued so user can retry",
            BatchTranslationManager.shouldAutoClearOnExit(
                com.yuu18id.mangatranslator.domain.model.BatchUiState(
                    pages = listOf(p1Done, p2Failed),
                    isProcessing = false,
                    completedCount = 1,
                    failedCount = 1
                )
            )
        )
        assertTrue(
            "100% completed idle batch must auto-clear when returning to Home",
            BatchTranslationManager.shouldAutoClearOnExit(
                com.yuu18id.mangatranslator.domain.model.BatchUiState(
                    pages = listOf(p1Done, p2Done),
                    isProcessing = false,
                    completedCount = 2,
                    failedCount = 0
                )
            )
        )
    }

    @Test
    fun testAppendUniquePagesDeduplicatesUrisAndAutoNamesBlankAlbumFromFolder() {
        var nextId = 1
        val initial = BatchTranslationManager.appendUniquePages(
            existingPages = emptyList(),
            entries = listOf(
                "content://tree/1/p1.jpg" to "p1.jpg",
                "content://tree/1/p2.jpg" to "p2.jpg",
                "content://tree/1/p1.jpg" to "p1.jpg"
            ),
            existingBatchName = "",
            folderName = "Doujin Ch 01",
            idGenerator = { "id_${nextId++}" }
        )

        assertEquals(2, initial.addedCount)
        assertEquals(2, initial.pages.size)
        assertEquals("Doujin Ch 01", initial.batchName)
        assertEquals(1, initial.pages[0].orderIndex)
        assertEquals(2, initial.pages[1].orderIndex)

        val appended = BatchTranslationManager.appendUniquePages(
            existingPages = initial.pages,
            entries = listOf(
                "content://tree/1/p2.jpg" to "p2.jpg",
                "content://tree/2/p3.jpg" to "p3.jpg"
            ),
            existingBatchName = initial.batchName,
            folderName = "Second Folder",
            idGenerator = { "id_${nextId++}" }
        )

        assertEquals(1, appended.addedCount)
        assertEquals(3, appended.pages.size)
        assertEquals("Doujin Ch 01", appended.batchName)
        assertEquals(3, appended.pages[2].orderIndex)
    }

    @Test
    fun testRemovePageStateUpdateResetsBatchMetadataWhenQueueBecomesEmpty() {
        val state = com.yuu18id.mangatranslator.domain.model.BatchUiState(
            pages = listOf(
                com.yuu18id.mangatranslator.domain.model.BatchPageItem("1", "u1", "p1.jpg", 1)
            ),
            currentBatchId = "batch_123",
            currentBatchName = "Doujin Ch 01",
            completedCount = 1
        )

        val stillHasPages = BatchTranslationManager.removePageStateUpdate(
            current = state,
            remaining = state.pages
        )
        assertEquals("Doujin Ch 01", stillHasPages.currentBatchName)
        assertEquals("batch_123", stillHasPages.currentBatchId)

        val emptied = BatchTranslationManager.removePageStateUpdate(
            current = state,
            remaining = emptyList(),
            resetSelection = com.yuu18id.mangatranslator.domain.model.TranslatorSelection(
                sourceLang = com.yuu18id.mangatranslator.domain.model.Language.KOR,
                targetLang = com.yuu18id.mangatranslator.domain.model.Language.IND,
                translatorType = com.yuu18id.mangatranslator.domain.model.TranslatorType.GEMINI
            )
        )
        assertEquals("", emptied.currentBatchName)
        assertEquals(null, emptied.currentBatchId)
        assertEquals(0, emptied.completedCount)
        assertEquals(com.yuu18id.mangatranslator.domain.model.Language.KOR, emptied.sourceLang)
        assertEquals(com.yuu18id.mangatranslator.domain.model.Language.IND, emptied.targetLang)
        assertEquals(com.yuu18id.mangatranslator.domain.model.TranslatorType.GEMINI, emptied.translatorType)
    }

    @Test
    fun testRestoreCheckpointBlocksSynthesizesBlockQuadsWithGeometryAndBubbleBounds() {
        val dtos = listOf(
            com.yuu18id.mangatranslator.data.local.model.TextBlockDto(
                text = "助けて…！",
                translatedText = "",
                left = 100f,
                top = 120f,
                right = 220f,
                bottom = 360f,
                angle = 0f,
                isVertical = true,
                bubbleLeft = 80f,
                bubbleTop = 90f,
                bubbleRight = 240f,
                bubbleBottom = 380f
            ),
            com.yuu18id.mangatranslator.data.local.model.TextBlockDto(
                text = "Wait!",
                translatedText = "",
                left = 300f,
                top = 200f,
                right = 460f,
                bottom = 260f,
                angle = 15f,
                isVertical = false
            )
        )

        val restored = BatchTranslationManager.restoreCheckpointBlocks(dtos)
        assertEquals(2, restored.size)

        assertEquals(1, restored[0].lines.size)
        assertTrue(restored[0].lines.first().isBlockLevel)
        assertTrue(restored[0].isVertical)
        assertEquals(100f, restored[0].lines.first().boundsMinX(), 0.01f)
        assertEquals(220f, restored[0].lines.first().boundsMaxX(), 0.01f)
        assertNotNullCompat(restored[0].bubbleBounds)

        assertEquals(1, restored[1].lines.size)
        assertTrue(restored[1].lines.first().isBlockLevel)
        assertEquals(15f, restored[1].lines.first().angle, 0.01f)
        assertEquals(160f, restored[1].lines.first().localWidth(), 0.5f)
        assertEquals(60f, restored[1].lines.first().localHeight(), 0.5f)
    }

    @Test
    fun testResolveNextDefaultBatchNameGeneratesUniqueBatchNumberAndSkipsCollisions() {
        val first = BatchTranslationManager.resolveNextDefaultBatchName(
            nextSequence = 1,
            existingNames = emptyList()
        )
        assertEquals("Batch #1" to 1, first)

        val skipped = BatchTranslationManager.resolveNextDefaultBatchName(
            nextSequence = 2,
            existingNames = listOf("Batch #1", "batch #2", "BATCH #3")
        )
        assertEquals("Batch #4" to 4, skipped)

        // Monotonic counter never reuses deleted earlier slots (e.g., #1 deleted when counter is 4)
        val afterDeletion = BatchTranslationManager.resolveNextDefaultBatchName(
            nextSequence = 4,
            existingNames = listOf("Batch #2", "Batch #3")
        )
        assertEquals("Batch #4" to 4, afterDeletion)
    }

    @Test
    fun testResolveUniqueFolderBatchNameDeduplicatesExistingFolderTitles() {
        assertEquals(
            "Chapter 1",
            BatchTranslationManager.resolveUniqueFolderBatchName("Chapter 1", listOf("Batch #1"))
        )
        assertEquals(
            "Chapter 1 (2)",
            BatchTranslationManager.resolveUniqueFolderBatchName("Chapter 1", listOf("chapter 1"))
        )
        assertEquals(
            "Chapter 1 (3)",
            BatchTranslationManager.resolveUniqueFolderBatchName(
                "  Chapter 1 ",
                listOf("Chapter 1", "chapter 1 (2)")
            )
        )
    }

    private fun assertNotNullCompat(value: Any?) {
        org.junit.Assert.assertNotNull(value)
    }
}
