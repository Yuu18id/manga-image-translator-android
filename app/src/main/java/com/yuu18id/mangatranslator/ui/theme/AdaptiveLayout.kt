package com.yuu18id.mangatranslator.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class WorkspacePaneMode {
    STACKED,
    SIDE_BY_SIDE
}

/**
 * Switches split workspaces (viewer/canvas + inspector/controls) to side-by-side panes on
 * wide viewports (`>= 840dp`) or landscape/height-constrained windows (`>= 540dp` wide when
 * wider than tall or `< 560dp` tall), preventing bottom bars from crushing the canvas.
 */
internal fun resolveWorkspacePaneMode(
    widthDp: Int,
    heightDp: Int
): WorkspacePaneMode {
    if (widthDp <= 0 || heightDp <= 0) return WorkspacePaneMode.STACKED
    return if (widthDp >= 840 || (widthDp >= 540 && (widthDp > heightDp || heightDp < 560))) {
        WorkspacePaneMode.SIDE_BY_SIDE
    } else {
        WorkspacePaneMode.STACKED
    }
}

/**
 * Computes a proportional max height for scrollable bottom-sheet lists and dropdowns so
 * compact landscape or split-screen windows never clip headers or action buttons off-screen.
 */
internal fun resolveSheetListMaxHeightDp(
    screenHeightDp: Int,
    fraction: Float = 0.48f,
    minDp: Int = 120,
    maxDp: Int = 380
): Int {
    if (screenHeightDp <= 0) return maxDp
    val boundedFraction = fraction.coerceIn(0.2f, 0.85f)
    val safeMax = maxDp.coerceAtLeast(1)
    val safeMin = minDp.coerceIn(1, (screenHeightDp / 2).coerceAtLeast(1))
    val proportional = (screenHeightDp * boundedFraction).toInt()
    return proportional.coerceAtMost(safeMax).coerceAtLeast(safeMin.coerceAtMost(safeMax))
}

internal enum class TopLevelNavChrome {
    BOTTOM_BAR,
    NAVIGATION_RAIL
}

/**
 * Uses a left-hand `NavigationRail` on medium/expanded screens (`>= 600dp` wide) and on
 * height-constrained landscape windows (`>= 480dp` wide and `< 460dp` tall) so vertical
 * space stays available for content on unfolded foldables, tablets, and landscape phones.
 */
internal fun resolveTopLevelNavChrome(
    widthDp: Int,
    heightDp: Int
): TopLevelNavChrome {
    if (widthDp <= 0 || heightDp <= 0) return TopLevelNavChrome.BOTTOM_BAR
    return if (widthDp >= 600 || (widthDp >= 480 && heightDp < 460)) {
        TopLevelNavChrome.NAVIGATION_RAIL
    } else {
        TopLevelNavChrome.BOTTOM_BAR
    }
}

/**
 * Returns symmetric horizontal padding in dp that preserves [minEdgePaddingDp] on compact
 * screens while centering content up to [maxContentWidthDp] on wide tablets/foldables.
 */
internal fun resolveCenteredHorizontalPaddingDp(
    containerWidthDp: Int,
    maxContentWidthDp: Int = 840,
    minEdgePaddingDp: Int = 16
): Int {
    if (containerWidthDp <= 0) return minEdgePaddingDp
    return ((containerWidthDp - maxContentWidthDp) / 2).coerceAtLeast(minEdgePaddingDp)
}

@Composable
internal fun adaptiveSheetListMaxHeight(
    fraction: Float = 0.48f,
    minDp: Int = 120,
    maxDp: Int = 380
): Dp {
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    return resolveSheetListMaxHeightDp(
        screenHeightDp = screenHeightDp,
        fraction = fraction,
        minDp = minDp,
        maxDp = maxDp
    ).dp
}
