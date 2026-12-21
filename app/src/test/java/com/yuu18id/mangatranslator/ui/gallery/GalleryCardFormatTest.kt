package com.yuu18id.mangatranslator.ui.gallery

import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

class GalleryCardFormatTest {

    @Test
    fun formatCompactHistoryDate_omitsYearForSameYearAndIncludesYearForPriorYear() {
        val zone = ZoneOffset.UTC
        val nowMs = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val sameYearMs = ZonedDateTime.of(2026, 12, 21, 8, 30, 0, 0, zone).toInstant().toEpochMilli()
        val priorYearMs = ZonedDateTime.of(2025, 11, 5, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals("Dec 21", formatCompactHistoryDate(sameYearMs, Locale.US, nowMs, zone))
        assertEquals("Nov 5, 2025", formatCompactHistoryDate(priorYearMs, Locale.US, nowMs, zone))
    }

    @Test
    fun resolveGalleryCardTitleAndMeta_formatsSingleAndAlbumCleanly() {
        val sampleItem = TranslationHistoryItem(
            id = 1L,
            thumbnailPath = "/tmp/orig.png",
            resultPath = "/tmp/res.png",
            sourceLang = Language.JPN,
            targetLang = Language.IND,
            translatorType = TranslatorType.GEMINI,
            textBlockCount = 4,
            timestamp = 1000L,
            processingTimeMs = 500L
        )

        val single = TranslationHistoryGroup.Single(sampleItem)
        assertEquals("Single Page", resolveGalleryCardTitle(single, "Single Page"))
        assertEquals("JPN \u2192 IND \u00B7 Dec 21", resolveGalleryCardMeta(single, "Dec 21"))

        val namedSingle = TranslationHistoryGroup.Single(sampleItem.copy(batchName = "One Shot", sourceLang = null))
        assertEquals("One Shot", resolveGalleryCardTitle(namedSingle, "Single Page"))
        assertEquals("AUTO \u2192 IND \u00B7 Dec 21", resolveGalleryCardMeta(namedSingle, "Dec 21"))

        val album = TranslationHistoryGroup.Album(
            batchId = "b1",
            title = "Batch #8",
            coverItem = sampleItem,
            pageItems = listOf(sampleItem, sampleItem.copy(id = 2L, pageIndex = 1)),
            pageCount = 2
        )
        assertEquals("Batch #8", resolveGalleryCardTitle(album, "Single Page"))
        assertEquals("JPN \u2192 IND \u00B7 Dec 21", resolveGalleryCardMeta(album, "Dec 21"))
    }
}
