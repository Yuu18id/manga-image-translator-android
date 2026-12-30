package com.yuu18id.mangatranslator.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal enum class WorkspacePaneMode {
    STACKED,
    SIDE_BY_SIDE,
    TABLETOP
}

/**
 * Switches split workspaces (viewer/canvas + inspector/controls) cleanly across phones,
 * 1:1 square foldables, tablets, landscape windows, and half-folded tabletop postures:
 * - Half-open horizontal hinge (`isTabletopPosture`) -> [WorkspacePaneMode.TABLETOP]
 *   (canvas above the hinge, controls below the hinge).
 * - Wide screens (`>= 840dp`), square/near-square unfolded foldables (`>= 640dp` wide and
 *   `width >= 0.82 * height`, where side-by-side roughly doubles portrait manga area), or
 *   landscape/height-constrained windows (`>= 540dp` wide when wider than tall or `< 560dp` tall)
 *   -> [WorkspacePaneMode.SIDE_BY_SIDE].
 * - Compact/tall portrait phones & narrow cover screens -> [WorkspacePaneMode.STACKED].
 */
internal fun resolveWorkspacePaneMode(
    widthDp: Int,
    heightDp: Int,
    isTabletopPosture: Boolean = false
): WorkspacePaneMode {
    if (widthDp <= 0 || heightDp <= 0) return WorkspacePaneMode.STACKED
    if (isTabletopPosture && heightDp >= 420) return WorkspacePaneMode.TABLETOP
    val isWideSquareFoldable = widthDp >= 640 && widthDp >= (heightDp * 0.82f)
    return if (widthDp >= 840 || isWideSquareFoldable || (widthDp >= 540 && (widthDp > heightDp || heightDp < 560))) {
        WorkspacePaneMode.SIDE_BY_SIDE
    } else {
        WorkspacePaneMode.STACKED
    }
}

/**
 * Computes a safe maximum height for stacked bottom control/inspector panels so tiny 1:1 cover
 * screens (e.g. Flip Flex Window ~340dp tall) and short split-screen windows always keep at
 * least ~45-50% of vertical space available for the manga canvas.
 */
internal fun resolveStackedPanelMaxHeightDp(
    containerHeightDp: Int,
    fraction: Float = 0.44f,
    minDp: Int = 96,
    maxDp: Int = 300
): Int {
    if (containerHeightDp <= 0) return maxDp
    val boundedFraction = fraction.coerceIn(0.25f, 0.55f)
    val proportional = (containerHeightDp * boundedFraction).roundToInt()
    val hardCeiling = (containerHeightDp * 0.50f).roundToInt().coerceAtLeast(64)
    val safeMax = maxDp.coerceAtMost(hardCeiling).coerceAtLeast(64)
    val safeMin = minDp.coerceAtMost(safeMax)
    return proportional.coerceIn(safeMin, safeMax)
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

/**
 * Keeps 2 columns comfortably on narrow foldable cover screens (e.g. 280-340dp wide) while
 * preserving spacious cards on standard phones and tablets.
 */
internal fun resolveGalleryGridMinSizeDp(availableWidthDp: Int): Int {
    return when {
        availableWidthDp <= 0 -> 152
        availableWidthDp < 340 -> 124
        availableWidthDp < 380 -> 140
        else -> 152
    }
}

/**
 * Caps continuous vertical webtoon strip width on wide tablets, unfolded foldables, and desktop
 * windows so panels remain crisp and comfortably readable instead of stretching to 1200dp+.
 */
internal fun resolveWebtoonMaxWidthDp(containerWidthDp: Int): Int {
    return if (containerWidthDp >= 720) 680 else containerWidthDp.coerceAtLeast(1)
}

/**
 * Returns true when the viewport is wide enough (or in vertical Book Mode hinge posture) to
 * render two manga pages side-by-side as a physical tankobon spread.
 */
internal fun supportsDualPageSpread(
    widthDp: Int,
    heightDp: Int,
    isBookPosture: Boolean = false
): Boolean {
    if (widthDp <= 0 || heightDp <= 0) return false
    if (isBookPosture && widthDp >= 560) return true
    return widthDp >= 780 && widthDp >= heightDp * 0.95f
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
