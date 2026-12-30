package com.yuu18id.mangatranslator.ui

import com.yuu18id.mangatranslator.domain.model.AppThemeMode
import com.yuu18id.mangatranslator.domain.model.BatchUiState
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.PipelineStage
import com.yuu18id.mangatranslator.domain.model.ReaderMode
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.gallery.GalleryFilter
import com.yuu18id.mangatranslator.ui.gallery.GallerySort
import com.yuu18id.mangatranslator.ui.gallery.filterAndSortGalleryItems
import com.yuu18id.mangatranslator.ui.home.HomeViewModel
import com.yuu18id.mangatranslator.ui.navigation.Screen
import com.yuu18id.mangatranslator.ui.settings.SettingsViewModel
import com.yuu18id.mangatranslator.ui.translate.resolvePipelineStepNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class UxOverhaulLogicTest {

    @Test
    fun defaultTranslationConfig_usesGoogleTranslateOutOfTheBox() {
        val config = TranslationConfig()
        assertEquals(TranslatorType.GOOGLE, config.translator.translatorType)
    }

    @Test
    fun languageFromLocale_mapsCommonLocalesAndFallsBackToEnglish() {
        assertEquals(Language.IND, Language.fromLocale(Locale("id", "ID")))
        assertEquals(Language.IND, Language.fromLocale(Locale("in", "ID")))
        assertEquals(Language.JPN, Language.fromLocale(Locale.JAPAN))
        assertEquals(Language.KOR, Language.fromLocale(Locale.KOREA))
        assertEquals(Language.CHS, Language.fromLocale(Locale.SIMPLIFIED_CHINESE))
        assertEquals(Language.CHT, Language.fromLocale(Locale.TRADITIONAL_CHINESE))
        assertEquals(Language.ENG, Language.fromLocale(Locale.US))
        assertEquals(Language.ENG, Language.fromLocale(Locale("zz", "ZZ")))
    }

    @Test
    fun readerModeAuto_resolvesWebtoonRtlMangaAndLtrComicProperly() {
        // Tall strip always resolves to Webtoon even if Japanese
        assertEquals(
            ReaderMode.WEBTOON,
            ReaderMode.resolveEffectiveMode(ReaderMode.AUTO, Language.JPN, pageAspectHeightOverWidth = 3.2f)
        )
        // Normal Japanese page resolves to Manga RTL
        assertEquals(
            ReaderMode.MANGA_RTL,
            ReaderMode.resolveEffectiveMode(ReaderMode.AUTO, Language.JPN, pageAspectHeightOverWidth = 1.4f)
        )
        // Korean manhwa resolves to Webtoon
        assertEquals(
            ReaderMode.WEBTOON,
            ReaderMode.resolveEffectiveMode(ReaderMode.AUTO, Language.KOR, pageAspectHeightOverWidth = 1.4f)
        )
        // Western comic / English resolves to Comic LTR
        assertEquals(
            ReaderMode.COMIC_LTR,
            ReaderMode.resolveEffectiveMode(ReaderMode.AUTO, Language.ENG, pageAspectHeightOverWidth = 1.4f)
        )
        // Explicit user choice overrides auto-detection
        assertEquals(
            ReaderMode.COMIC_LTR,
            ReaderMode.resolveEffectiveMode(ReaderMode.COMIC_LTR, Language.JPN, pageAspectHeightOverWidth = 4.0f)
        )
    }

    @Test
    fun galleryFilterAndSort_filtersChaptersSinglesSearchAndSortsCleanly() {
        val singleItem = TranslationHistoryItem(
            id = 1L,
            thumbnailPath = "/o1.png",
            resultPath = "/r1.png",
            sourceLang = Language.JPN,
            targetLang = Language.IND,
            translatorType = TranslatorType.GOOGLE,
            textBlockCount = 4,
            timestamp = 1000L,
            processingTimeMs = 500L,
            batchName = "Zeta One-Shot"
        )
        val albumItem = TranslationHistoryItem(
            id = 2L,
            thumbnailPath = "/o2.png",
            resultPath = "/r2.png",
            sourceLang = Language.KOR,
            targetLang = Language.ENG,
            translatorType = TranslatorType.GEMINI,
            textBlockCount = 6,
            timestamp = 2000L,
            processingTimeMs = 700L,
            batchId = "b1",
            batchName = "Alpha Chapter 1",
            pageIndex = 0
        )
        val groups = listOf(
            TranslationHistoryGroup.Single(singleItem),
            TranslationHistoryGroup.Album("b1", "Alpha Chapter 1", albumItem, listOf(albumItem), 1)
        )

        assertEquals(1, filterAndSortGalleryItems(groups, GalleryFilter.CHAPTERS, GallerySort.NEWEST, "", "Single Page").size)
        assertEquals(1, filterAndSortGalleryItems(groups, GalleryFilter.SINGLES, GallerySort.NEWEST, "", "Single Page").size)
        assertEquals(1, filterAndSortGalleryItems(groups, GalleryFilter.ALL, GallerySort.NEWEST, "alpha", "Single Page").size)
        assertEquals(1, filterAndSortGalleryItems(groups, GalleryFilter.ALL, GallerySort.NEWEST, "ind", "Single Page").size)

        val sortedAz = filterAndSortGalleryItems(groups, GalleryFilter.ALL, GallerySort.NAME_AZ, "", "Single Page")
        assertEquals("album_b1", sortedAz.first().key)

        val sortedOldest = filterAndSortGalleryItems(groups, GalleryFilter.ALL, GallerySort.OLDEST, "", "Single Page")
        assertEquals("single_1", sortedOldest.first().key)
    }

    @Test
    fun settingsRouteAndStorageFormat_workCleanly() {
        assertEquals("settings", Screen.Settings.createRoute(null))
        assertEquals("settings?provider=GEMINI", Screen.Settings.createRoute(TranslatorType.GEMINI))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStoredName("DARK"))
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromStoredName("invalid"))
        assertEquals("0 MB", SettingsViewModel.formatStorageSize(0L))
        assertEquals("512 KB", SettingsViewModel.formatStorageSize(512L * 1024L))
        assertEquals("2.5 MB", SettingsViewModel.formatStorageSize((2.5 * 1024 * 1024).toLong()))
        assertEquals(1, resolvePipelineStepNumber(PipelineStage.DETECTION))
        assertEquals(5, resolvePipelineStepNumber(PipelineStage.RENDERING))
    }

    @Test
    fun homeOnboarding_showsOnlyForFreshInstallWithNoHistory() {
        val freshState = HomeViewModel.buildUiState(
            history = emptyList(),
            batchState = BatchUiState(),
            onboardingCompleted = false
        )
        assertTrue(freshState.showOnboarding)

        val completedState = HomeViewModel.buildUiState(
            history = emptyList(),
            batchState = BatchUiState(),
            onboardingCompleted = true
        )
        assertFalse(completedState.showOnboarding)
    }
}
