package com.yuu18id.mangatranslator.ui.batch

import androidx.compose.runtime.Immutable
import com.yuu18id.mangatranslator.domain.model.BatchPageItem
import com.yuu18id.mangatranslator.domain.model.BatchPageStatus

internal enum class BatchPageFilter {
    ALL,
    DONE,
    FAILED,
    QUEUED
}

@Immutable
internal data class IndexedBatchPage(
    val originalIndex: Int,
    val item: BatchPageItem
)

@Immutable
internal data class BatchFilterCounts(
    val all: Int,
    val done: Int,
    val failed: Int,
    val queued: Int
) {
    val activeBucketCount: Int
        get() = (if (done > 0) 1 else 0) +
            (if (failed > 0) 1 else 0) +
            (if (queued > 0) 1 else 0)

    /**
     * Only display status filter chips when there are multiple pages spread across at least
     * two status buckets (e.g. Done + Queued, or Done + Failed), avoiding redundant chrome
     * before a run starts or once every page has completed.
     */
    val showFilterBar: Boolean
        get() = all > 1 && activeBucketCount >= 2
}

internal fun BatchPageItem.matchesFilter(filter: BatchPageFilter): Boolean = when (filter) {
    BatchPageFilter.ALL -> true
    BatchPageFilter.DONE -> status == BatchPageStatus.COMPLETED
    BatchPageFilter.FAILED -> status == BatchPageStatus.FAILED
    BatchPageFilter.QUEUED -> status != BatchPageStatus.COMPLETED && status != BatchPageStatus.FAILED
}

internal fun computeBatchFilterCounts(pages: List<BatchPageItem>): BatchFilterCounts {
    var done = 0
    var failed = 0
    var queued = 0
    for (page in pages) {
        when (page.status) {
            BatchPageStatus.COMPLETED -> done++
            BatchPageStatus.FAILED -> failed++
            else -> queued++
        }
    }
    return BatchFilterCounts(
        all = pages.size,
        done = done,
        failed = failed,
        queued = queued
    )
}

internal fun filterBatchPages(
    pages: List<BatchPageItem>,
    filter: BatchPageFilter
): List<IndexedBatchPage> {
    if (filter == BatchPageFilter.ALL) {
        return pages.mapIndexed { index, item -> IndexedBatchPage(index, item) }
    }
    return buildList {
        pages.forEachIndexed { index, item ->
            if (item.matchesFilter(filter)) {
                add(IndexedBatchPage(index, item))
            }
        }
    }
}

internal fun resolveEffectiveBatchFilter(
    requested: BatchPageFilter,
    counts: BatchFilterCounts
): BatchPageFilter {
    if (!counts.showFilterBar) return BatchPageFilter.ALL
    return when (requested) {
        BatchPageFilter.ALL -> BatchPageFilter.ALL
        BatchPageFilter.DONE -> if (counts.done > 0) BatchPageFilter.DONE else BatchPageFilter.ALL
        BatchPageFilter.FAILED -> if (counts.failed > 0) BatchPageFilter.FAILED else BatchPageFilter.ALL
        BatchPageFilter.QUEUED -> if (counts.queued > 0) BatchPageFilter.QUEUED else BatchPageFilter.ALL
    }
}

internal fun resolveBatchLazyListTargetIndex(
    filteredPages: List<IndexedBatchPage>,
    targetPageId: String,
    headerItemCount: Int
): Int? {
    val filteredPos = filteredPages.indexOfFirst { it.item.id == targetPageId }
    if (filteredPos < 0) return null
    return headerItemCount.coerceAtLeast(0) + filteredPos
}
