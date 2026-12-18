package com.yuu18id.mangatranslator.domain.model

import androidx.compose.runtime.Immutable

/**
 * Grouped translation history entry shared across both [com.yuu18id.mangatranslator.ui.home.HomeViewModel]
 * and [com.yuu18id.mangatranslator.ui.gallery.GalleryViewModel] so single-page translations and
 * multi-page batch chapters render consistently everywhere in the app.
 */
@Immutable
sealed interface TranslationHistoryGroup {
    val key: String
    val timestamp: Long
    val coverPath: String
    val sourceLang: Language?
    val targetLang: Language
    val allIds: List<Long>

    @Immutable
    data class Single(
        val item: TranslationHistoryItem
    ) : TranslationHistoryGroup {
        override val key: String get() = "single_${item.id}"
        override val timestamp: Long get() = item.timestamp
        override val coverPath: String get() = if (item.resultPath.isNotBlank()) item.resultPath else item.thumbnailPath
        override val sourceLang: Language? get() = item.sourceLang
        override val targetLang: Language get() = item.targetLang
        override val allIds: List<Long> get() = listOf(item.id)
    }

    @Immutable
    data class Album(
        val batchId: String,
        val title: String,
        val coverItem: TranslationHistoryItem,
        val pageItems: List<TranslationHistoryItem>,
        val pageCount: Int
    ) : TranslationHistoryGroup {
        override val key: String get() = "album_$batchId"
        override val timestamp: Long get() = pageItems.maxOfOrNull { it.timestamp } ?: coverItem.timestamp
        override val coverPath: String get() = if (coverItem.resultPath.isNotBlank()) coverItem.resultPath else coverItem.thumbnailPath
        override val sourceLang: Language? get() = resolveDominantSourceLang(pageItems, coverItem.sourceLang)
        override val targetLang: Language get() = coverItem.targetLang
        override val allIds: List<Long> get() = pageItems.map { it.id }
    }

    companion object {
        internal fun resolveDominantSourceLang(
            pageItems: List<TranslationHistoryItem>,
            fallback: Language? = null
        ): Language? {
            if (pageItems.isEmpty()) return fallback
            val counts = LinkedHashMap<Language, Int>()
            for (page in pageItems) {
                val lang = page.sourceLang ?: continue
                counts[lang] = (counts[lang] ?: 0) + 1
            }
            if (counts.isEmpty()) return null
            val maxCount = counts.values.max()
            if (fallback != null && counts[fallback] == maxCount) {
                return fallback
            }
            return counts.entries.firstOrNull { it.value == maxCount }?.key ?: fallback
        }
        /**
         * Groups raw page-level [items] by `batchId` into [Album] entries (when 2+ pages share a batchId)
         * and [Single] entries, ordered newest-first with pages inside each chapter sorted by `pageIndex`.
         */
        fun groupHistoryItems(items: List<TranslationHistoryItem>): List<TranslationHistoryGroup> {
            if (items.isEmpty()) return emptyList()

            val pagesByBatchId = HashMap<String, MutableList<TranslationHistoryItem>>()
            for (item in items) {
                val bId = item.batchId
                if (!bId.isNullOrBlank()) {
                    pagesByBatchId.getOrPut(bId) { mutableListOf() }.add(item)
                }
            }

            val result = mutableListOf<TranslationHistoryGroup>()
            val processedBatchIds = HashSet<String>()

            for (item in items) {
                val bId = item.batchId
                if (!bId.isNullOrBlank()) {
                    if (!processedBatchIds.add(bId)) continue

                    val batchPages = pagesByBatchId[bId].orEmpty().sortedBy { it.pageIndex }
                    if (batchPages.size > 1) {
                        val cover = batchPages.first()
                        result.add(
                            Album(
                                batchId = bId,
                                title = cover.batchName?.takeIf { it.isNotBlank() }
                                    ?: "Chapter (${batchPages.size} Pages)",
                                coverItem = cover,
                                pageItems = batchPages,
                                pageCount = batchPages.size
                            )
                        )
                    } else if (batchPages.isNotEmpty()) {
                        result.add(Single(batchPages.first()))
                    }
                } else {
                    result.add(Single(item))
                }
            }
            return result.sortedByDescending { it.timestamp }
        }
    }
}
