package com.yuu18id.mangatranslator.ui.theme

import com.yuu18id.mangatranslator.ui.reader.buildReaderSpreads
import com.yuu18id.mangatranslator.ui.reader.spreadIndexForPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {

    @Test
    fun resolveWorkspacePaneMode_handlesPhonesFoldablesTabletopAndSplitScreen() {
        // Standard & narrow cover portrait phones stay stacked
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 300, heightDp = 840))
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 360, heightDp = 800))
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 412, heightDp = 915))

        // Tall portrait unfolded foldable (~673x841) keeps portrait stacked area for manga pages
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 673, heightDp = 841))

        // Square / near-square unfolded 1:1 foldables (e.g. 700x700, 680x760) switch side-by-side
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 700, heightDp = 700))
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 680, heightDp = 760))

        // Landscape phones, wide foldables, and tablets switch side-by-side
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 780, heightDp = 360))
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 841, heightDp = 673))
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 960, heightDp = 600))
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 600, heightDp = 500))

        // Half-opened horizontal hinge prioritizes Tabletop posture (canvas top, controls bottom)
        assertEquals(
            WorkspacePaneMode.TABLETOP,
            resolveWorkspacePaneMode(widthDp = 700, heightDp = 700, isTabletopPosture = true)
        )

        // Cramped portrait split-screen (<540dp wide) stays stacked cleanly with scrollable controls
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 400, heightDp = 390))
    }

    @Test
    fun resolveStackedPanelMaxHeightDp_neverCrushesCanvasOnTinySquareCoverScreens() {
        // Flip cover / tiny 1:1 split-screen (~320dp tall) keeps panel <= 50% of screen height
        val flipCap = resolveStackedPanelMaxHeightDp(containerHeightDp = 320, fraction = 0.44f, minDp = 104, maxDp = 300)
        assertEquals(141, flipCap)
        assertTrue(flipCap <= 160)

        // Standard phone (~840dp tall) caps cleanly at maxDp
        assertEquals(300, resolveStackedPanelMaxHeightDp(containerHeightDp = 840, fraction = 0.44f, minDp = 104, maxDp = 300))
    }

    @Test
    fun resolveSheetListMaxHeightDp_scalesProportionallyOnShortScreensAndCapsOnTall() {
        // Tall portrait phone caps at maxDp
        assertEquals(380, resolveSheetListMaxHeightDp(screenHeightDp = 900, fraction = 0.48f, minDp = 120, maxDp = 380))

        // Short landscape / split-screen (~360dp tall) shrinks cleanly instead of overflowing 360dp/400dp
        val landscapeMax = resolveSheetListMaxHeightDp(screenHeightDp = 360, fraction = 0.46f, minDp = 110, maxDp = 400)
        assertEquals(165, landscapeMax)
        assertTrue(landscapeMax < 200)

        // Very tight split-screen (~200dp tall) never asks for taller than screenHeightDp / 2
        val tinyMax = resolveSheetListMaxHeightDp(screenHeightDp = 200, fraction = 0.46f, minDp = 160, maxDp = 400)
        assertEquals(100, tinyMax)
    }

    @Test
    fun resolveTopLevelNavChrome_switchesToRailOnWideAndShortLandscapeScreens() {
        assertEquals(TopLevelNavChrome.BOTTOM_BAR, resolveTopLevelNavChrome(widthDp = 300, heightDp = 840))
        assertEquals(TopLevelNavChrome.BOTTOM_BAR, resolveTopLevelNavChrome(widthDp = 412, heightDp = 915))
        assertEquals(TopLevelNavChrome.BOTTOM_BAR, resolveTopLevelNavChrome(widthDp = 400, heightDp = 400))

        // Unfolded foldable, tablet, and landscape phone reclaim vertical height with NavigationRail
        assertEquals(TopLevelNavChrome.NAVIGATION_RAIL, resolveTopLevelNavChrome(widthDp = 673, heightDp = 841))
        assertEquals(TopLevelNavChrome.NAVIGATION_RAIL, resolveTopLevelNavChrome(widthDp = 1024, heightDp = 768))
        assertEquals(TopLevelNavChrome.NAVIGATION_RAIL, resolveTopLevelNavChrome(widthDp = 780, heightDp = 360))
        assertEquals(TopLevelNavChrome.NAVIGATION_RAIL, resolveTopLevelNavChrome(widthDp = 520, heightDp = 410))
    }

    @Test
    fun resolveCenteredHorizontalPaddingDp_preservesEdgePaddingOnNarrowAndCentersOnWide() {
        assertEquals(16, resolveCenteredHorizontalPaddingDp(containerWidthDp = 360, maxContentWidthDp = 840, minEdgePaddingDp = 16))
        assertEquals(16, resolveCenteredHorizontalPaddingDp(containerWidthDp = 840, maxContentWidthDp = 840, minEdgePaddingDp = 16))
        assertEquals(130, resolveCenteredHorizontalPaddingDp(containerWidthDp = 1100, maxContentWidthDp = 840, minEdgePaddingDp = 16))
    }

    @Test
    fun extremeAspectRatioHelpers_handleCoverScreensTabletsPosturesAndDualSpreads() {
        // Ultra-narrow Z Fold cover (~296dp content width) keeps 2 gallery columns
        assertEquals(124, resolveGalleryGridMinSizeDp(296))
        assertEquals(152, resolveGalleryGridMinSizeDp(400))

        // Webtoon width is capped on tablets/foldables, full width on phones
        assertEquals(390, resolveWebtoonMaxWidthDp(390))
        assertEquals(680, resolveWebtoonMaxWidthDp(1280))

        // Dual-page spread eligibility
        assertFalse(supportsDualPageSpread(widthDp = 412, heightDp = 915, isBookPosture = false))
        assertTrue(supportsDualPageSpread(widthDp = 673, heightDp = 841, isBookPosture = true))
        assertTrue(supportsDualPageSpread(widthDp = 1024, heightDp = 768, isBookPosture = false))

        // Spread pairing math
        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), buildReaderSpreads(totalPages = 5, dualPage = true))
        assertEquals(1, spreadIndexForPage(pageIndex = 3, dualPage = true, totalSpreads = 3))
        assertEquals(2, spreadIndexForPage(pageIndex = 4, dualPage = true, totalSpreads = 3))

        // Hinge posture mapping
        assertTrue(resolveDevicePostureFromHinge(false, true, false, 0f, 0f, 0f, 0f) is DevicePosture.Normal)
        assertTrue(resolveDevicePostureFromHinge(true, true, true, 350f, 0f, 16f, 700f) is DevicePosture.Tabletop)
        assertTrue(resolveDevicePostureFromHinge(true, false, true, 0f, 340f, 700f, 16f) is DevicePosture.Book)
    }
}
