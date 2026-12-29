package com.yuu18id.mangatranslator.ui.batch

import com.yuu18id.mangatranslator.domain.model.BatchPageItem
import com.yuu18id.mangatranslator.domain.model.BatchPageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchUiHelpersTest {

    private fun page(id: String, status: BatchPageStatus, order: Int = 1) = BatchPageItem(
        id = id,
        uriString = "content://test/$id",
        fileName = "$id.jpg",
        orderIndex = order,
        status = status
    )

    @Test
    fun filterCounts_hidesFilterBarWhenAllPagesShareOneBucket() {
        val allQueued = listOf(
            page("p1", BatchPageStatus.QUEUED, 1),
            page("p2", BatchPageStatus.IDLE, 2),
            page("p3", BatchPageStatus.PROCESSING, 3)
        )
        val countsQueued = computeBatchFilterCounts(allQueued)
        assertEquals(BatchFilterCounts(all = 3, done = 0, failed = 0, queued = 3), countsQueued)
        assertFalse(countsQueued.showFilterBar)

        val allDone = listOf(
            page("p1", BatchPageStatus.COMPLETED, 1),
            page("p2", BatchPageStatus.COMPLETED, 2)
        )
        val countsDone = computeBatchFilterCounts(allDone)
        assertEquals(BatchFilterCounts(all = 2, done = 2, failed = 0, queued = 0), countsDone)
        assertFalse(countsDone.showFilterBar)
    }

    @Test
    fun filterCounts_showsFilterBarWhenPagesSpanMultipleBuckets() {
        val pages = listOf(
            page("p1", BatchPageStatus.COMPLETED, 1),
            page("p2", BatchPageStatus.FAILED, 2),
            page("p3", BatchPageStatus.PROCESSING, 3),
            page("p4", BatchPageStatus.QUEUED, 4),
            page("p5", BatchPageStatus.CANCELLED, 5)
        )
        val counts = computeBatchFilterCounts(pages)
        assertEquals(BatchFilterCounts(all = 5, done = 1, failed = 1, queued = 3), counts)
        assertTrue(counts.showFilterBar)
    }

    @Test
    fun filterBatchPages_preservesOriginalIndicesForActions() {
        val pages = listOf(
            page("p1", BatchPageStatus.COMPLETED, 1),
            page("p2", BatchPageStatus.FAILED, 2),
            page("p3", BatchPageStatus.COMPLETED, 3),
            page("p4", BatchPageStatus.FAILED, 4),
            page("p5", BatchPageStatus.PROCESSING, 5)
        )

        val failed = filterBatchPages(pages, BatchPageFilter.FAILED)
        assertEquals(listOf(1, 3), failed.map { it.originalIndex })
        assertEquals(listOf("p2", "p4"), failed.map { it.item.id })

        val queued = filterBatchPages(pages, BatchPageFilter.QUEUED)
        assertEquals(listOf(4), queued.map { it.originalIndex })
        assertEquals(listOf("p5"), queued.map { it.item.id })
    }

    @Test
    fun resolveEffectiveBatchFilter_fallsBackToAllWhenSelectedBucketEmpties() {
        val countsWithoutFailed = BatchFilterCounts(all = 4, done = 2, failed = 0, queued = 2)
        assertEquals(
            BatchPageFilter.ALL,
            resolveEffectiveBatchFilter(BatchPageFilter.FAILED, countsWithoutFailed)
        )
        assertEquals(
            BatchPageFilter.DONE,
            resolveEffectiveBatchFilter(BatchPageFilter.DONE, countsWithoutFailed)
        )

        val allCompleted = BatchFilterCounts(all = 4, done = 4, failed = 0, queued = 0)
        assertEquals(
            BatchPageFilter.ALL,
            resolveEffectiveBatchFilter(BatchPageFilter.DONE, allCompleted)
        )
    }

    @Test
    fun resolveBatchLazyListTargetIndex_offsetsByHeaderCountAndReturnsNullIfFilteredOut() {
        val pages = listOf(
            page("p1", BatchPageStatus.COMPLETED, 1),
            page("p2", BatchPageStatus.PROCESSING, 2),
            page("p3", BatchPageStatus.QUEUED, 3)
        )
        val allIndexed = filterBatchPages(pages, BatchPageFilter.ALL)
        assertEquals(1, resolveBatchLazyListTargetIndex(allIndexed, "p2", headerItemCount = 0))
        assertEquals(3, resolveBatchLazyListTargetIndex(allIndexed, "p2", headerItemCount = 2))

        val doneOnly = filterBatchPages(pages, BatchPageFilter.DONE)
        assertNull(resolveBatchLazyListTargetIndex(doneOnly, "p2", headerItemCount = 0))
        assertEquals(0, resolveBatchLazyListTargetIndex(doneOnly, "p1", headerItemCount = 0))
    }
}
