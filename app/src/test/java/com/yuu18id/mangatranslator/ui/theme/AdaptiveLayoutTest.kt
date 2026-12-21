package com.yuu18id.mangatranslator.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {

    @Test
    fun resolveWorkspacePaneMode_handlesPhonesFoldablesAndSplitScreen() {
        // Standard & narrow cover portrait phones stay stacked
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 300, heightDp = 840))
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 360, heightDp = 800))
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 412, heightDp = 915))

        // Tall portrait unfolded foldable (~673x841) keeps portrait stacked area for manga pages
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 673, heightDp = 841))

        // Landscape phones, wide foldables, and tablets switch side-by-side
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 780, heightDp = 360))
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 841, heightDp = 673))
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 960, heightDp = 600))
        assertEquals(WorkspacePaneMode.SIDE_BY_SIDE, resolveWorkspacePaneMode(widthDp = 600, heightDp = 500))

        // Cramped portrait split-screen (<540dp wide) stays stacked cleanly with scrollable controls
        assertEquals(WorkspacePaneMode.STACKED, resolveWorkspacePaneMode(widthDp = 400, heightDp = 390))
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
}
