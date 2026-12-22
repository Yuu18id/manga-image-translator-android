package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintOperation
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTextOverlayMode
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTouchUpHelper
import com.yuu18id.mangatranslator.data.ml.inpainting.MaskPoint
import com.yuu18id.mangatranslator.data.ml.inpainting.StagedMaskStroke
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.rendering.LayoutResult
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper
import com.yuu18id.mangatranslator.data.rendering.TextFontFallback
import com.yuu18id.mangatranslator.data.rendering.TextLayoutEngine
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.Locale

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface EditorDependenciesEntryPoint {
    fun fontManager(): FontManager
    fun textLayoutEngine(): TextLayoutEngine
    fun settingsRepository(): SettingsRepository
}

internal data class BlockTileSpec(
    val padX: Float,
    val padY: Float,
    val tileScale: Float,
    val tileWidthPx: Int,
    val tileHeightPx: Int
)

internal fun computeBlockTileSpec(
    boxWidth: Float,
    boxHeight: Float,
    layoutTotalWidth: Float,
    layoutTotalHeight: Float,
    fontSize: Float,
    isOutlineEnabled: Boolean,
    desiredTileScale: Float,
    outlineWidthRatio: Float? = null,
    jitterAmount: Float = 0f,
    flowMode: TextFlowMode = TextFlowMode.NORMAL
): BlockTileSpec? {
    if (boxWidth <= 0f || boxHeight <= 0f || desiredTileScale <= 0f) return null
    val strokeExtra = if (isOutlineEnabled) {
        TextBlock.computeEffectiveStrokeWidth(fontSize, outlineWidthRatio) * 0.70f + 4f
    } else {
        4f
    }
    val safeJitter = TextBlock.clampJitterAmount(jitterAmount)
    val sfxMarginX = fontSize * (safeJitter * 0.28f + if (flowMode == TextFlowMode.CASCADE) 0.18f else 0f)
    val sfxMarginY = fontSize * (safeJitter * 0.28f + when (flowMode) {
        TextFlowMode.ARCH -> 0.42f
        TextFlowMode.WAVE -> 0.34f
        TextFlowMode.CASCADE -> 0.18f
        TextFlowMode.NORMAL -> 0f
    })
    val overflowX = max(0f, layoutTotalWidth - boxWidth) + fontSize * 0.35f + sfxMarginX
    val overflowY = max(0f, layoutTotalHeight - boxHeight) + fontSize * 0.35f + sfxMarginY
    val padX = ceil((strokeExtra + overflowX).toDouble()).toFloat()
    val padY = ceil((strokeExtra + overflowY).toDouble()).toFloat()

    val logicalW = boxWidth + padX * 2f
    val logicalH = boxHeight + padY * 2f
    if (logicalW <= 0f || logicalH <= 0f) return null

    val maxTileDim = 768f
    val maxTileArea = 512f * 512f
    val maxScaleByDim = min(maxTileDim / logicalW, maxTileDim / logicalH)
    val maxScaleByArea = sqrt(maxTileArea / (logicalW * logicalH))
    val effectiveScale = min(desiredTileScale, min(maxScaleByDim, maxScaleByArea)).coerceAtMost(3.0f)
    if (effectiveScale < 0.75f) return null

    val tileW = ceil((logicalW * effectiveScale).toDouble()).toInt().coerceAtLeast(1)
    val tileH = ceil((logicalH * effectiveScale).toDouble()).toInt().coerceAtLeast(1)
    return BlockTileSpec(
        padX = padX,
        padY = padY,
        tileScale = effectiveScale,
        tileWidthPx = tileW,
        tileHeightPx = tileH
    )
}

internal data class SettledHighZoomSpec(
    val displayScale: Float = 0f,
    val visLeft: Float = 0f,
    val visTop: Float = 0f,
    val visRight: Float = 0f,
    val visBottom: Float = 0f
)

internal fun doesBlockIntersectExpandedViewport(
    block: EditableRenderBlock,
    visLeft: Float,
    visTop: Float,
    visRight: Float,
    visBottom: Float
): Boolean {
    val b = block.bounds
    if (abs(block.angle) <= 0.01f) {
        return b.right >= visLeft && b.left <= visRight && b.bottom >= visTop && b.top <= visBottom
    }
    val cx = b.centerX()
    val cy = b.centerY()
    val halfRadius = hypot(b.width().toDouble(), b.height().toDouble()).toFloat() * 0.5f
    return (cx + halfRadius) >= visLeft &&
        (cx - halfRadius) <= visRight &&
        (cy + halfRadius) >= visTop &&
        (cy - halfRadius) <= visBottom
}

internal fun shouldDrawBlockAsCrispVector(
    block: EditableRenderBlock,
    settledSpec: SettledHighZoomSpec,
    tileScale: Float,
    hasValidTile: Boolean,
    isActivelyResizing: Boolean
): Boolean {
    if (isActivelyResizing || !hasValidTile) return true
    if (settledSpec.displayScale <= 0f) return false
    if (settledSpec.displayScale <= tileScale * 1.35f) return false
    return doesBlockIntersectExpandedViewport(
        block = block,
        visLeft = settledSpec.visLeft,
        visTop = settledSpec.visTop,
        visRight = settledSpec.visRight,
        visBottom = settledSpec.visBottom
    )
}

private class CachedBlockRenderEntry(
    val rawTranslatedText: String,
    val rawOriginalText: String,
    val width: Float,
    val height: Float,
    val rawLanguage: Language?,
    val rawIsVertical: Boolean,
    val customFontSize: Float?,
    val customAlignment: TextAlignment,
    val customFontStyle: CustomFontStyle,
    val customFontFamily: CustomFontFamily,
    val customImportedFontId: String?,
    val isOutlineEnabled: Boolean,
    val customOutlineWidthRatio: Float?,
    val customLineSpacingMultiplier: Float,
    val customLetterSpacing: Float,
    val customHyphenWrap: Boolean?,
    val customJitterAmount: Float,
    val customJitterSeed: Int,
    val customFlowMode: TextFlowMode,
    val textToRender: String,
    val effectiveLang: Language,
    val isEffectiveVertical: Boolean,
    val typeface: android.graphics.Typeface,
    val fontFallback: TextFontFallback?,
    val layoutResult: LayoutResult
) {
    var tileBitmap: Bitmap? = null
    var tilePadX: Float = 0f
    var tilePadY: Float = 0f
    var tileScale: Float = 0f
    var tileDesiredScale: Float = 0f
    var tileBytes: Int = 0
    var tileTextColor: Int = 0
    var tileStrokeColor: Int = 0
    var tileCustomBgColor: Int? = null
    var tileOutlineWidthRatio: Float? = null
    var hasBakedTile: Boolean = false
    var lastUsedStamp: Long = 0L

    fun matchesLayout(block: EditableRenderBlock, defaultRenderConfig: RenderConfig): Boolean {
        val b = block.bounds
        val effOutlineRatio = block.effectiveOutlineWidthRatio(defaultRenderConfig)
        val effLineSpacing = block.effectiveLineSpacingMultiplier(defaultRenderConfig)
        val effLetterSpacing = block.effectiveLetterSpacing(defaultRenderConfig)
        val effHyphenWrap = block.customHyphenWrap ?: defaultRenderConfig.defaultHyphenWrap
        val effJitterAmount = block.effectiveJitterAmount()
        val effJitterSeed = block.effectiveJitterSeed()
        val effFlowMode = block.effectiveFlowMode()
        return abs(width - b.width()) < 0.01f &&
            abs(height - b.height()) < 0.01f &&
            rawTranslatedText == block.translatedText &&
            rawOriginalText == block.originalText &&
            rawLanguage == block.language &&
            rawIsVertical == block.isVertical &&
            customFontSize == block.customFontSize &&
            customAlignment == block.customAlignment &&
            customFontStyle == block.customFontStyle &&
            customFontFamily == block.customFontFamily &&
            customImportedFontId == block.customImportedFontId &&
            isOutlineEnabled == block.isOutlineEnabled &&
            customOutlineWidthRatio == effOutlineRatio &&
            abs(customLineSpacingMultiplier - effLineSpacing) < 0.0001f &&
            abs(customLetterSpacing - effLetterSpacing) < 0.0001f &&
            customHyphenWrap == effHyphenWrap &&
            abs(customJitterAmount - effJitterAmount) < 0.0001f &&
            customJitterSeed == effJitterSeed &&
            customFlowMode == effFlowMode
    }

    fun matchesTileAppearance(
        block: EditableRenderBlock,
        desiredScale: Float,
        defaultRenderConfig: RenderConfig
    ): Boolean {
        if (!hasBakedTile) return false
        val bmp = tileBitmap
        if (bmp == null || bmp.isRecycled) return false
        if (abs(tileDesiredScale - desiredScale) > 0.25f) return false
        val textColor = block.getEffectiveTextColor()
        val strokeColor = block.getEffectiveStrokeColor(textColor)
        return tileTextColor == textColor &&
            tileStrokeColor == strokeColor &&
            tileCustomBgColor == block.customBgColor &&
            tileOutlineWidthRatio == block.effectiveOutlineWidthRatio(defaultRenderConfig)
    }

    fun clearTile(): Int {
        val freed = tileBytes
        tileBitmap = null
        tileBytes = 0
        tileScale = 0f
        tileDesiredScale = 0f
        tilePadX = 0f
        tilePadY = 0f
        hasBakedTile = false
        return freed
    }
}

private class EditorBlockRenderCache(
    private val maxTileBytes: Int = 20 * 1024 * 1024
) {
    private val entries = LinkedHashMap<Int, CachedBlockRenderEntry>()
    private var totalTileBytes: Int = 0
    private var stampCounter: Long = 0L
    private val retainedIds = HashSet<Int>()

    fun nextStamp(): Long = ++stampCounter

    fun pruneToActiveBlocks(blocks: List<EditableRenderBlock>) {
        if (entries.size <= blocks.size) return
        retainedIds.clear()
        for (blk in blocks) retainedIds.add(blk.id)
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (e.key !in retainedIds) {
                totalTileBytes -= e.value.clearTile()
                iter.remove()
            }
        }
    }

    fun getOrComputeLayout(
        block: EditableRenderBlock,
        languageDetector: LanguageDetector,
        fontManager: FontManager,
        layoutEngine: TextLayoutEngine,
        defaultRenderConfig: RenderConfig
    ): CachedBlockRenderEntry {
        val stamp = nextStamp()
        val existing = entries[block.id]
        if (existing != null && existing.matchesLayout(block, defaultRenderConfig)) {
            existing.lastUsedStamp = stamp
            return existing
        }
        if (existing != null) {
            totalTileBytes -= existing.clearTile()
        }

        val b = block.bounds
        val textToRender = TextPostProcessor.processText(block.translatedText, block.originalText)
        val effectiveLang = block.language ?: languageDetector.detectScript(textToRender) ?: Language.ENG
        val blockTypeface = fontManager.getTypefaceForLanguage(
            language = effectiveLang,
            fontStyle = block.customFontStyle,
            fontFamily = block.customFontFamily,
            importedFontId = block.customImportedFontId
        )
        val blockFallback = fontManager.getFallbackSpec(
            language = effectiveLang,
            fontStyle = block.customFontStyle,
            fontFamily = block.customFontFamily,
            importedFontId = block.customImportedFontId
        )
        val isCJK = effectiveLang in EDITOR_CJK_LANGUAGES
        val effFlowMode = block.effectiveFlowMode()
        val effJitterAmount = block.effectiveJitterAmount()
        val effJitterSeed = block.effectiveJitterSeed()
        val isEffectiveVertical = isCJK && block.isVertical && effFlowMode != TextFlowMode.CASCADE
        val effectiveOutlineRatio = block.effectiveOutlineWidthRatio(defaultRenderConfig)
        val effectiveLineSpacing = block.effectiveLineSpacingMultiplier(defaultRenderConfig)
        val effectiveLetterSpacing = block.effectiveLetterSpacing(defaultRenderConfig)
        val effectiveHyphenWrap = block.customHyphenWrap ?: defaultRenderConfig.defaultHyphenWrap
        val computedLayout = if (textToRender.isBlank()) {
            LayoutResult(
                emptyList(), 16f, 0f, 0f, emptyList(),
                effectiveLineSpacing, effectiveLetterSpacing,
                effFlowMode, effJitterAmount, effJitterSeed
            )
        } else {
            val renderConfig = RenderConfig(
                alignment = block.customAlignment,
                direction = if (isEffectiveVertical) com.yuu18id.mangatranslator.domain.model.TextDirection.VERTICAL else com.yuu18id.mangatranslator.domain.model.TextDirection.HORIZONTAL,
                disableFontBorder = !block.isOutlineEnabled
            )
            if (block.customFontSize != null) {
                layoutEngine.layoutWithFontSize(
                    text = textToRender,
                    targetWidth = b.width(),
                    targetHeight = b.height(),
                    fontSize = block.customFontSize,
                    language = effectiveLang,
                    config = renderConfig,
                    isVertical = isEffectiveVertical,
                    fontStyle = block.customFontStyle,
                    fontFamily = block.customFontFamily,
                    importedFontId = block.customImportedFontId,
                    outlineWidthRatio = effectiveOutlineRatio,
                    lineSpacingMultiplier = effectiveLineSpacing,
                    letterSpacing = effectiveLetterSpacing,
                    useHyphenWrap = effectiveHyphenWrap,
                    flowMode = effFlowMode,
                    jitterAmount = effJitterAmount,
                    jitterSeed = effJitterSeed
                )
            } else {
                layoutEngine.calculateLayout(
                    text = textToRender,
                    targetWidth = b.width(),
                    targetHeight = b.height(),
                    estimatedOriginalFontSize = b.height() / 3f,
                    language = effectiveLang,
                    config = renderConfig,
                    isVertical = isEffectiveVertical,
                    fontStyle = block.customFontStyle,
                    fontFamily = block.customFontFamily,
                    importedFontId = block.customImportedFontId,
                    outlineWidthRatio = effectiveOutlineRatio,
                    lineSpacingMultiplier = effectiveLineSpacing,
                    letterSpacing = effectiveLetterSpacing,
                    useHyphenWrap = effectiveHyphenWrap,
                    flowMode = effFlowMode,
                    jitterAmount = effJitterAmount,
                    jitterSeed = effJitterSeed
                )
            }
        }

        val created = CachedBlockRenderEntry(
            rawTranslatedText = block.translatedText,
            rawOriginalText = block.originalText,
            width = b.width(),
            height = b.height(),
            rawLanguage = block.language,
            rawIsVertical = block.isVertical,
            customFontSize = block.customFontSize,
            customAlignment = block.customAlignment,
            customFontStyle = block.customFontStyle,
            customFontFamily = block.customFontFamily,
            customImportedFontId = block.customImportedFontId,
            isOutlineEnabled = block.isOutlineEnabled,
            customOutlineWidthRatio = effectiveOutlineRatio,
            customLineSpacingMultiplier = effectiveLineSpacing,
            customLetterSpacing = effectiveLetterSpacing,
            customHyphenWrap = effectiveHyphenWrap,
            customJitterAmount = effJitterAmount,
            customJitterSeed = effJitterSeed,
            customFlowMode = effFlowMode,
            textToRender = textToRender,
            effectiveLang = effectiveLang,
            isEffectiveVertical = isEffectiveVertical,
            typeface = blockTypeface,
            fontFallback = blockFallback,
            layoutResult = computedLayout
        ).apply {
            lastUsedStamp = stamp
        }
        entries[block.id] = created
        return created
    }

    fun ensureTileBaked(
        block: EditableRenderBlock,
        entry: CachedBlockRenderEntry,
        desiredTileScale: Float,
        defaultRenderConfig: RenderConfig,
        fillPaint: Paint,
        strokePaint: Paint,
        bgFillPaint: Paint,
        drawScratch: MangaTextDrawHelper.DrawScratch,
        localBoundsScratch: RectF
    ) {
        if (entry.matchesTileAppearance(block, desiredTileScale, defaultRenderConfig)) return

        val oldBytes = entry.clearTile()
        totalTileBytes -= oldBytes

        val b = block.bounds
        val effOutlineRatio = block.effectiveOutlineWidthRatio(defaultRenderConfig)
        val spec = computeBlockTileSpec(
            boxWidth = b.width(),
            boxHeight = b.height(),
            layoutTotalWidth = entry.layoutResult.totalWidth,
            layoutTotalHeight = entry.layoutResult.totalHeight,
            fontSize = entry.layoutResult.fontSize,
            isOutlineEnabled = block.isOutlineEnabled,
            desiredTileScale = desiredTileScale,
            outlineWidthRatio = effOutlineRatio,
            jitterAmount = entry.customJitterAmount,
            flowMode = entry.customFlowMode
        ) ?: return

        val neededBytes = spec.tileWidthPx * spec.tileHeightPx * 4
        if (neededBytes > maxTileBytes) return

        while (totalTileBytes + neededBytes > maxTileBytes) {
            var oldestEntry: CachedBlockRenderEntry? = null
            var oldestStamp = Long.MAX_VALUE
            for (candidate in entries.values) {
                if (candidate !== entry && candidate.hasBakedTile && candidate.lastUsedStamp < oldestStamp) {
                    oldestStamp = candidate.lastUsedStamp
                    oldestEntry = candidate
                }
            }
            if (oldestEntry == null) break
            totalTileBytes -= oldestEntry.clearTile()
        }

        val bmp = try {
            Bitmap.createBitmap(spec.tileWidthPx, spec.tileHeightPx, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return
        }

        val tileCanvas = android.graphics.Canvas(bmp)
        tileCanvas.scale(spec.tileScale, spec.tileScale)
        tileCanvas.translate(spec.padX, spec.padY)

        localBoundsScratch.set(0f, 0f, b.width(), b.height())
        val blockTextColor = block.getEffectiveTextColor()
        val blockStrokeColor = block.getEffectiveStrokeColor(blockTextColor)

        if (block.customBgColor != null) {
            MangaTextDrawHelper.drawBlockBackgroundFill(
                tileCanvas,
                localBoundsScratch,
                block.customBgColor,
                bgFillPaint
            )
        }

        if (entry.textToRender.isNotBlank() && entry.layoutResult.lines.isNotEmpty()) {
            fillPaint.typeface = entry.typeface
            strokePaint.typeface = entry.typeface
            fillPaint.color = blockTextColor
            strokePaint.color = blockStrokeColor
            fillPaint.alpha = 255
            strokePaint.alpha = 255

            val fontSize = entry.layoutResult.fontSize
            val paintLetterSpacing = if (entry.isEffectiveVertical || entry.customFlowMode == TextFlowMode.CASCADE) 0f else entry.layoutResult.letterSpacing
            fillPaint.textSize = fontSize
            strokePaint.textSize = fontSize
            fillPaint.letterSpacing = paintLetterSpacing
            strokePaint.letterSpacing = paintLetterSpacing
            strokePaint.strokeWidth = TextBlock.computeEffectiveStrokeWidth(fontSize, effOutlineRatio)

            if (entry.isEffectiveVertical) {
                MangaTextDrawHelper.drawVerticalText(
                    canvas = tileCanvas,
                    layoutResult = entry.layoutResult,
                    bounds = localBoundsScratch,
                    textPaint = fillPaint,
                    strokePaint = strokePaint,
                    disableFontBorder = !block.isOutlineEnabled,
                    fontFallback = entry.fontFallback,
                    scratch = drawScratch
                )
            } else {
                MangaTextDrawHelper.drawHorizontalText(
                    canvas = tileCanvas,
                    layoutResult = entry.layoutResult,
                    bounds = localBoundsScratch,
                    textPaint = fillPaint,
                    strokePaint = strokePaint,
                    alignment = block.customAlignment,
                    disableFontBorder = !block.isOutlineEnabled,
                    fontFallback = entry.fontFallback,
                    scratch = drawScratch
                )
            }
        }

        runCatching { bmp.prepareToDraw() }

        val actualBytes = bmp.allocationByteCount.coerceAtLeast(neededBytes)
        entry.tileBitmap = bmp
        entry.tilePadX = spec.padX
        entry.tilePadY = spec.padY
        entry.tileScale = spec.tileScale
        entry.tileDesiredScale = desiredTileScale
        entry.tileBytes = actualBytes
        entry.tileTextColor = blockTextColor
        entry.tileStrokeColor = blockStrokeColor
        entry.tileCustomBgColor = block.customBgColor
        entry.tileOutlineWidthRatio = effOutlineRatio
        entry.hasBakedTile = true
        totalTileBytes += actualBytes
    }

    fun clear() {
        entries.clear()
        totalTileBytes = 0
    }
}

private class StagedMaskBitmapCache {
    private var cachedStrokes: List<StagedMaskStroke> = emptyList()
    private var cachedTintColor: Int = 0
    private var cachedImageW: Int = 0
    private var cachedImageH: Int = 0
    var bitmap: Bitmap? = null
        private set
    var boundsLeft: Float = 0f
        private set
    var boundsTop: Float = 0f
        private set
    var boundsRight: Float = 0f
        private set
    var boundsBottom: Float = 0f
        private set

    private fun strokesMatch(current: List<StagedMaskStroke>): Boolean {
        if (cachedStrokes.size != current.size) return false
        for (i in current.indices) {
            if (cachedStrokes[i] !== current[i]) return false
        }
        return true
    }

    fun getOrRebuild(
        strokes: List<StagedMaskStroke>,
        tintColor: Int,
        imageWidth: Int,
        imageHeight: Int,
        scratchPath: android.graphics.Path,
        scratchPaint: Paint
    ): Bitmap? {
        if (strokes.isEmpty() || imageWidth <= 0 || imageHeight <= 0) {
            clear()
            return null
        }
        val existing = bitmap
        if (existing != null && !existing.isRecycled &&
            cachedTintColor == tintColor &&
            cachedImageW == imageWidth &&
            cachedImageH == imageHeight &&
            strokesMatch(strokes)
        ) {
            return existing
        }

        val bounds = InpaintTouchUpHelper.computeDirtyStrokeBounds(
            strokes = strokes,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            extraPaddingPx = 8
        )
        if (bounds == null || bounds.width <= 0 || bounds.height <= 0) {
            clear()
            return null
        }

        val area = bounds.width.toLong() * bounds.height.toLong()
        val maxArea = 1024L * 1024L
        val cacheScale = if (area > maxArea) sqrt(maxArea.toDouble() / area.toDouble()).toFloat() else 1.0f
        val bmpW = ceil((bounds.width * cacheScale).toDouble()).toInt().coerceAtLeast(1)
        val bmpH = ceil((bounds.height * cacheScale).toDouble()).toInt().coerceAtLeast(1)

        val nextBmp = try {
            Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            clear()
            return null
        }

        val canvas = android.graphics.Canvas(nextBmp)
        if (cacheScale < 1.0f) {
            canvas.scale(cacheScale, cacheScale)
        }
        InpaintTouchUpHelper.drawStrokesToCanvas(
            canvas = canvas,
            strokes = strokes,
            originX = bounds.left.toFloat(),
            originY = bounds.top.toFloat(),
            paintColor = tintColor,
            useClearEraser = true,
            scratchPath = scratchPath,
            scratchPaint = scratchPaint
        )
        runCatching { nextBmp.prepareToDraw() }

        cachedStrokes = strokes.toList()
        cachedTintColor = tintColor
        cachedImageW = imageWidth
        cachedImageH = imageHeight
        bitmap = nextBmp
        boundsLeft = bounds.left.toFloat()
        boundsTop = bounds.top.toFloat()
        boundsRight = bounds.left.toFloat() + bmpW / cacheScale
        boundsBottom = bounds.top.toFloat() + bmpH / cacheScale
        return nextBmp
    }

    fun clear() {
        cachedStrokes = emptyList()
        bitmap = null
    }
}

private val EDITOR_CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)

private enum class CanvasDragMode {
    NONE,
    PAN,
    MOVE_BOX,
    RESIZE_CORNER_0, // Top-Left
    RESIZE_CORNER_1, // Top-Right
    RESIZE_CORNER_2, // Bottom-Right
    RESIZE_CORNER_3, // Bottom-Left
    ROTATE_BOX,
    DRAW_NEW_BOX
}

private class OverlayDrawScratch {
    var lastGuideDashScale: Float = -1f
    var cachedGuideDashEffect: android.graphics.DashPathEffect? = null
    var lastNewBoxDashScale: Float = -1f
    var cachedNewBoxDashEffect: android.graphics.DashPathEffect? = null
    var lastLoupeColor: Int = 0
    var lastLoupeHexLabel: String = "#000000"
    var lastAnglePillValue: Int = Int.MIN_VALUE
    var lastAnglePillLabel: String = ""
}

@Composable
fun RenderEditorCanvas(
    inpaintedBitmap: ImageBitmap,
    blocks: List<EditableRenderBlock>,
    selectedBlockId: Int?,
    onSelectBlock: (Int?) -> Unit,
    onUpdateBlock: (EditableRenderBlock) -> Unit,
    modifier: Modifier = Modifier,
    isAddBoxMode: Boolean = false,
    onAddNewBox: (RectF) -> Unit = {},
    originalBitmap: ImageBitmap? = null,
    showOriginal: Boolean = false,
    isEyedropperActive: Boolean = false,
    onColorSampled: ((Int) -> Unit)? = null,
    isInpaintMode: Boolean = false,
    inpaintOperation: InpaintOperation = InpaintOperation.AI_CLEAN,
    isInpaintEraser: Boolean = false,
    inpaintBrushRadiusPx: Float = 24f,
    stagedMaskStrokes: List<StagedMaskStroke> = emptyList(),
    onAddMaskStroke: (StagedMaskStroke) -> Unit = {},
    inpaintTextOverlayMode: InpaintTextOverlayMode = InpaintTextOverlayMode.DIMMED,
    activeLiveEditBlockId: Int? = null,
    defaultRenderConfig: RenderConfig = RenderConfig(),
    isPaintStyleMode: Boolean = false,
    paintSourceBlockId: Int? = null,
    lastPaintedBlockId: Int? = null,
    lastPaintedEventToken: Int = 0
) {
    val context = LocalContext.current
    val viewConfiguration = LocalViewConfiguration.current
    val (fontManager, layoutEngine) = remember(context) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            EditorDependenciesEntryPoint::class.java
        )
        Pair(entryPoint.fontManager(), entryPoint.textLayoutEngine())
    }
    val languageDetector = remember { LanguageDetector() }
    val blockRenderCache = remember { EditorBlockRenderCache() }
    val stagedMaskCache = remember { StagedMaskBitmapCache() }
    val textDrawScratch = remember { MangaTextDrawHelper.DrawScratch() }
    val localBoundsScratch = remember { RectF() }
    val tileDstRect = remember { RectF() }
    val stagedMaskDstRect = remember { RectF() }
    val stagedMaskSrcBounds = remember { Rect() }
    val liveStrokePathScratch = remember { android.graphics.Path() }
    val liveStrokePaintScratch = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val singleLiveStrokeBuffer = remember { ArrayList<StagedMaskStroke>(1) }
    val opaqueMaskPaint = remember { Paint().apply { alpha = 255 } }
    val tileBitmapPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var settledHighZoomSpec by remember { mutableStateOf(SettledHighZoomSpec()) }
    var activeResizingBlockId by remember { mutableStateOf<Int?>(null) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    var activeDragModeUi by remember { mutableStateOf(CanvasDragMode.NONE) }
    var rotatingBlockId by remember { mutableStateOf<Int?>(null) }
    var liveDrawingStartPt by remember { mutableStateOf<PointF?>(null) }
    var liveDrawingCurrentPt by remember { mutableStateOf<PointF?>(null) }

    val imageWidth = inpaintedBitmap.width.toFloat()
    val imageHeight = inpaintedBitmap.height.toFloat()

    val currentBlocks by rememberUpdatedState(blocks)
    val currentSelectedBlockId by rememberUpdatedState(selectedBlockId)
    val currentOnSelectBlock by rememberUpdatedState(onSelectBlock)
    val currentOnUpdateBlock by rememberUpdatedState(onUpdateBlock)
    val currentIsAddBoxMode by rememberUpdatedState(isAddBoxMode)
    val currentOnAddNewBox by rememberUpdatedState(onAddNewBox)
    val currentIsEyedropperActive by rememberUpdatedState(isEyedropperActive)
    val currentOnColorSampled by rememberUpdatedState(onColorSampled)
    val currentShowOriginal by rememberUpdatedState(showOriginal)
    val currentIsInpaintMode by rememberUpdatedState(isInpaintMode)
    val currentInpaintOperation by rememberUpdatedState(inpaintOperation)
    val currentIsInpaintEraser by rememberUpdatedState(isInpaintEraser)
    val currentBrushRadiusPx by rememberUpdatedState(inpaintBrushRadiusPx)
    val currentStagedMaskStrokes by rememberUpdatedState(stagedMaskStrokes)
    val currentOnAddMaskStroke by rememberUpdatedState(onAddMaskStroke)
    val currentInpaintTextOverlayMode by rememberUpdatedState(inpaintTextOverlayMode)
    val currentLiveEditBlockId by rememberUpdatedState(activeLiveEditBlockId)
    val currentDefaultRenderConfig by rememberUpdatedState(defaultRenderConfig)
    val currentIsPaintStyleMode by rememberUpdatedState(isPaintStyleMode)
    val currentPaintSourceBlockId by rememberUpdatedState(paintSourceBlockId)
    val paintFlashAlpha = remember { Animatable(0f) }

    LaunchedEffect(lastPaintedEventToken) {
        if (lastPaintedEventToken > 0 && lastPaintedBlockId != null) {
            paintFlashAlpha.snapTo(1f)
            paintFlashAlpha.animateTo(0f, animationSpec = tween(durationMillis = 420))
        }
    }

    var eyedropperScreenPos by remember { mutableStateOf<Offset?>(null) }
    var eyedropperImgPt by remember { mutableStateOf<PointF?>(null) }
    var sampledColorInt by remember { mutableStateOf<Int?>(null) }
    val liveMaskPoints = remember { mutableStateListOf<MaskPoint>() }
    var brushCursorImgPt by remember { mutableStateOf<MaskPoint?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            blockRenderCache.clear()
            stagedMaskCache.clear()
        }
    }

    DisposableEffect(isInpaintMode) {
        onDispose {
            liveMaskPoints.clear()
            brushCursorImgPt = null
        }
    }

    DisposableEffect(isEyedropperActive) {
        if (!isEyedropperActive) {
            eyedropperScreenPos = null
            eyedropperImgPt = null
            sampledColorInt = null
        }
        onDispose {
            eyedropperScreenPos = null
            eyedropperImgPt = null
            sampledColorInt = null
        }
    }

    val sampleSourceBitmap = remember(originalBitmap, inpaintedBitmap) {
        (originalBitmap ?: inpaintedBitmap).asAndroidBitmap()
    }
    val useMacroPixelBitmap by remember(imageWidth, imageHeight) {
        derivedStateOf {
            if (!currentIsInpaintMode || viewportSize.width <= 0 || viewportSize.height <= 0 || imageWidth <= 0f || imageHeight <= 0f) {
                false
            } else {
                val baseScale = min(viewportSize.width / imageWidth, viewportSize.height / imageHeight)
                baseScale * scale >= 4.0f
            }
        }
    }

    // Remembered Paint objects for zero-allocation 60 FPS rendering
    val fillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = android.graphics.Color.BLACK
        }
    }
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
    }
    val borderPaint = remember {
        Paint().apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(255, 255, 152, 0)
        }
    }
    val bgHighlightPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(40, 255, 152, 0)
        }
    }
    val shadowPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(100, 0, 0, 0)
        }
    }
    val handleFillPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.WHITE
        }
    }
    val handleBorderPaint = remember {
        Paint().apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(255, 255, 107, 0)
        }
    }
    val bgFillPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val newBoxFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(0x44, 0x4C, 0xAF, 0x50)
        }
    }
    val newBoxStrokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.rgb(0x4C, 0xAF, 0x50)
        }
    }
    val maskLayerPaint = remember {
        Paint().apply { alpha = 128 }
    }
    val brushRingOuterPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(235, 255, 255, 255)
        }
    }
    val brushRingInnerPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(210, 20, 20, 20)
        }
    }
    val macroPixelPaint = remember {
        Paint().apply {
            isFilterBitmap = false
        }
    }
    val stemShadowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(140, 0, 0, 0)
        }
    }
    val stemLinePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val centerDotPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(255, 109, 0)
            style = Paint.Style.FILL
        }
    }
    val guidePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(160, 255, 171, 0)
        }
    }
    val activeRotateKnobFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.rgb(255, 109, 0)
        }
    }
    val rotateArcPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
    }
    val rotateTipArrowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    }
    val rotateArcRect = remember { RectF() }
    val rotateArrowPath = remember { android.graphics.Path() }
    val cornerXs = remember { FloatArray(4) }
    val cornerYs = remember { FloatArray(4) }
    val pillTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
    }
    val pillBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC111111.toInt()
        }
    }
    val pillRect = remember { RectF() }
    val pillFontMetrics = remember { Paint.FontMetrics() }
    val loupeClipPath = remember { android.graphics.Path() }
    val bgLoupePaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.DKGRAY
        }
    }
    val ringPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 14f
        }
    }
    val ringBorderPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = android.graphics.Color.WHITE
        }
    }
    val ringShadowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = android.graphics.Color.BLACK
        }
    }
    val crossPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.RED
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
    }
    val loupeTextBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(220, 0, 0, 0)
            style = Paint.Style.FILL
        }
    }
    val loupeTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 30f
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val loupeTagRect = remember { RectF() }
    val newBoxDrawRect = remember { RectF() }
    val overlayScratch = remember { OverlayDrawScratch() }
    val paintSourceBorderPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.rgb(0, 188, 212)
        }
    }
    val paintSourceFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(30, 0, 188, 212)
        }
    }
    val paintFlashFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    }
    val paintFlashBorderPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
    }

    fun clampOffset(off: Offset, s: Float, viewW: Float, viewH: Float, fitW: Float, fitH: Float): Offset =
        clampCanvasOffset(off, s, viewW, viewH, fitW, fitH)

    fun refreshSettledHighZoom(
        s: Float,
        off: Offset,
        canvasW: Float,
        canvasH: Float,
        baseScale: Float,
        fitWidth: Float,
        fitHeight: Float
    ) {
        val displayScale = baseScale * s
        if (displayScale <= 2.8f || canvasW <= 0f || canvasH <= 0f) {
            if (settledHighZoomSpec.displayScale != 0f) {
                settledHighZoomSpec = SettledHighZoomSpec()
            }
            return
        }
        val centerX = canvasW / 2f + off.x
        val centerY = canvasH / 2f + off.y
        val imgLeft = centerX - (fitWidth * s) / 2f
        val imgTop = centerY - (fitHeight * s) / 2f
        val padW = canvasW * 0.5f
        val padH = canvasH * 0.5f
        settledHighZoomSpec = SettledHighZoomSpec(
            displayScale = displayScale,
            visLeft = (-padW - imgLeft) / displayScale,
            visTop = (-padH - imgTop) / displayScale,
            visRight = (canvasW + padW - imgLeft) / displayScale,
            visBottom = (canvasH + padH - imgTop) / displayScale
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color(0xFF181818))
            .onSizeChanged { newSize ->
                val prevSize = viewportSize
                if (prevSize != newSize) {
                    if (prevSize.width > 0 && prevSize.height > 0 &&
                        newSize.width > 0 && newSize.height > 0 &&
                        imageWidth > 0f && imageHeight > 0f
                    ) {
                        val (adjustedScale, adjustedOffset) = adjustZoomPanForViewportResize(
                            currentScale = scale,
                            currentOffset = offset,
                            oldCanvasW = prevSize.width.toFloat(),
                            oldCanvasH = prevSize.height.toFloat(),
                            newCanvasW = newSize.width.toFloat(),
                            newCanvasH = newSize.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight
                        )
                        scale = adjustedScale
                        offset = adjustedOffset
                        val newBaseScale = min(newSize.width / imageWidth, newSize.height / imageHeight)
                        refreshSettledHighZoom(
                            s = adjustedScale,
                            off = adjustedOffset,
                            canvasW = newSize.width.toFloat(),
                            canvasH = newSize.height.toFloat(),
                            baseScale = newBaseScale,
                            fitWidth = imageWidth * newBaseScale,
                            fitHeight = imageHeight * newBaseScale
                        )
                    }
                    viewportSize = newSize
                }
            }
            .pointerInput(imageWidth, imageHeight, isEyedropperActive, isInpaintMode, isPaintStyleMode) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val canvasW = size.width.toFloat()
                    val canvasH = size.height.toFloat()

                    if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@awaitEachGesture

                    val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
                    val fitWidth = imageWidth * baseScale
                    val fitHeight = imageHeight * baseScale
                    val maxZoomScale = maxEditorZoomScale(baseScale)
                    val boxDragSlopPx = max(12f, viewConfiguration.touchSlop * 0.55f)
                    val handleDragSlopPx = max(4f, viewConfiguration.touchSlop * 0.25f)

                    fun screenToImageUnclamped(pos: Offset, s: Float, off: Offset): PointF {
                        val cX = canvasW / 2f + off.x
                        val cY = canvasH / 2f + off.y
                        val iLeft = cX - (fitWidth * s) / 2f
                        val iTop = cY - (fitHeight * s) / 2f
                        val dScale = baseScale * s
                        val ix = (pos.x - iLeft) / dScale
                        val iy = (pos.y - iTop) / dScale
                        return PointF(ix, iy)
                    }

                    fun screenToImage(pos: Offset, s: Float, off: Offset): PointF {
                        val u = screenToImageUnclamped(pos, s, off)
                        return PointF(u.x.coerceIn(0f, imageWidth), u.y.coerceIn(0f, imageHeight))
                    }

                    fun imageToScreenPtr(pt: PointF, s: Float, off: Offset): Offset {
                        val cX = canvasW / 2f + off.x
                        val cY = canvasH / 2f + off.y
                        val iLeft = cX - (fitWidth * s) / 2f
                        val iTop = cY - (fitHeight * s) / 2f
                        val dScale = baseScale * s
                        return Offset(iLeft + pt.x * dScale, iTop + pt.y * dScale)
                    }

                    if (currentIsEyedropperActive) {
                        fun sampleEyedropperAt(screenPos: Offset, notifyCallback: Boolean): Int {
                            val imgPt = screenToImage(screenPos, scale, offset)
                            val px = imgPt.x.toInt().coerceIn(0, sampleSourceBitmap.width - 1)
                            val py = imgPt.y.toInt().coerceIn(0, sampleSourceBitmap.height - 1)
                            val col = sampleSourceBitmap.getPixel(px, py)
                            eyedropperScreenPos = screenPos
                            eyedropperImgPt = PointF(px.toFloat(), py.toFloat())
                            sampledColorInt = col
                            if (notifyCallback) {
                                currentOnColorSampled?.invoke(col)
                            }
                            return col
                        }

                        val priorSampledColor = sampledColorInt
                        val startPos = firstDown.position
                        val initialColor = sampleEyedropperAt(startPos, notifyCallback = false)
                        var didPinchZoom = false
                        var didDragSample = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val downPointers = event.changes.filter { it.pressed }
                            if (downPointers.isEmpty()) break

                            if (downPointers.size >= 2) {
                                val (newScale, newOffset) = computePinchZoomPan(
                                    currentScale = scale,
                                    currentOffset = offset,
                                    zoom = event.calculateZoom(),
                                    pan = event.calculatePan(),
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    canvasW = canvasW,
                                    canvasH = canvasH,
                                    fitWidth = fitWidth,
                                    fitHeight = fitHeight,
                                    maxScale = maxZoomScale
                                )
                                scale = newScale
                                offset = newOffset
                                // Hide loupe during 2-finger zoom/pan so it never freezes out-of-sync with the viewport.
                                eyedropperScreenPos = null
                                eyedropperImgPt = null
                                if (!didDragSample) {
                                    sampledColorInt = priorSampledColor
                                }
                                didPinchZoom = true

                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1 && !didPinchZoom) {
                                didDragSample = true
                                sampleEyedropperAt(downPointers[0].position, notifyCallback = true)
                                downPointers[0].consume()
                            }
                        }
                        if (!didPinchZoom && !didDragSample) {
                            currentOnColorSampled?.invoke(initialColor)
                        }
                        if (didPinchZoom) {
                            refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                        }
                        return@awaitEachGesture
                    }

                    if (currentIsInpaintMode) {
                        val startPos = firstDown.position
                        val startImgPt = screenToImage(startPos, scale, offset)
                        val startMaskPt = MaskPoint(startImgPt.x, startImgPt.y)
                        val gestureStartMs = System.currentTimeMillis()
                        var strokeDistancePx = 0f
                        var lastScreenPos = startPos
                        var cancelledForZoom = false
                        var didPinchZoom = false

                        liveMaskPoints.clear()
                        liveMaskPoints.add(startMaskPt)
                        brushCursorImgPt = startMaskPt

                        while (true) {
                            val event = awaitPointerEvent()
                            val downPointers = event.changes.filter { it.pressed }
                            if (downPointers.isEmpty()) break

                            if (downPointers.size >= 2) {
                                if (!cancelledForZoom &&
                                    (strokeDistancePx < 16f || (System.currentTimeMillis() - gestureStartMs) < 140L)
                                ) {
                                    liveMaskPoints.clear()
                                    cancelledForZoom = true
                                }
                                brushCursorImgPt = null

                                val (newScale, newOffset) = computePinchZoomPan(
                                    currentScale = scale,
                                    currentOffset = offset,
                                    zoom = event.calculateZoom(),
                                    pan = event.calculatePan(),
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    canvasW = canvasW,
                                    canvasH = canvasH,
                                    fitWidth = fitWidth,
                                    fitHeight = fitHeight,
                                    maxScale = maxZoomScale
                                )
                                scale = newScale
                                offset = newOffset
                                didPinchZoom = true
                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1 && !cancelledForZoom) {
                                val change = downPointers[0]
                                val delta = (change.position - lastScreenPos).getDistance()
                                if (delta >= 2.0f) {
                                    strokeDistancePx += delta
                                    lastScreenPos = change.position
                                    val pt = screenToImage(change.position, scale, offset)
                                    val maskPt = MaskPoint(pt.x, pt.y)
                                    liveMaskPoints.add(maskPt)
                                    brushCursorImgPt = maskPt
                                }
                                change.consume()
                            }
                        }

                        if (!cancelledForZoom && liveMaskPoints.isNotEmpty()) {
                            currentOnAddMaskStroke(
                                StagedMaskStroke(
                                    points = liveMaskPoints.toList(),
                                    radiusPx = currentBrushRadiusPx,
                                    isEraser = currentIsInpaintEraser
                                )
                            )
                        }
                        liveMaskPoints.clear()
                        brushCursorImgPt = null
                        if (didPinchZoom) {
                            refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                        }
                        return@awaitEachGesture
                    }

                    if (currentIsPaintStyleMode) {
                        val startPos = firstDown.position
                        var movedPastSlop = false
                        var didPinchZoom = false
                        var didPanViewport = false
                        var lastPanPos = startPos
                        val touchSlopPx = viewConfiguration.touchSlop

                        while (true) {
                            val event = awaitPointerEvent()
                            val downPointers = event.changes.filter { it.pressed }
                            if (downPointers.isEmpty()) break

                            if (downPointers.size >= 2) {
                                movedPastSlop = true
                                didPinchZoom = true
                                val (newScale, newOffset) = computePinchZoomPan(
                                    currentScale = scale,
                                    currentOffset = offset,
                                    zoom = event.calculateZoom(),
                                    pan = event.calculatePan(),
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    canvasW = canvasW,
                                    canvasH = canvasH,
                                    fitWidth = fitWidth,
                                    fitHeight = fitHeight,
                                    maxScale = maxZoomScale
                                )
                                scale = newScale
                                offset = newOffset
                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1) {
                                val change = downPointers[0]
                                if (scale > 1.01f && (change.position - startPos).getDistance() > touchSlopPx) {
                                    movedPastSlop = true
                                }
                                if (movedPastSlop && scale > 1.01f) {
                                    val delta = change.position - lastPanPos
                                    val maxOffX = max(0f, (fitWidth * scale - canvasW) / 2f)
                                    val maxOffY = max(0f, (fitHeight * scale - canvasH) / 2f)
                                    offset = Offset(
                                        x = (offset.x + delta.x).coerceIn(-maxOffX, maxOffX),
                                        y = (offset.y + delta.y).coerceIn(-maxOffY, maxOffY)
                                    )
                                    didPanViewport = true
                                }
                                lastPanPos = change.position
                                change.consume()
                            }
                        }

                        if (didPinchZoom || didPanViewport) {
                            refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                        } else if (!movedPastSlop) {
                            val tapImgPt = screenToImageUnclamped(startPos, scale, offset)
                            val hitBlock = currentBlocks.asReversed().firstOrNull {
                                it.containsPoint(tapImgPt.x, tapImgPt.y)
                            }
                            if (hitBlock != null && hitBlock.id != currentPaintSourceBlockId) {
                                currentOnSelectBlock(hitBlock.id)
                            }
                        }
                        return@awaitEachGesture
                    }

                    val startPos = firstDown.position
                    val startImgPt = screenToImage(startPos, scale, offset)
                    val startImgPtUnclamped = screenToImageUnclamped(startPos, scale, offset)
                    val currentDisplayScale = baseScale * scale
                    val stemDistancePx = 32.dp.toPx()

                    var dragMode = CanvasDragMode.NONE
                    var initialBlock = currentBlocks.find { it.id == currentSelectedBlockId }
                    var pendingSelectBlockId: Int? = null
                    var rotatePivotScreen = Offset.Zero
                    var rotateStartAngleRad = 0.0

                    if (currentIsAddBoxMode) {
                        dragMode = CanvasDragMode.DRAW_NEW_BOX
                        liveDrawingStartPt = startImgPt
                        liveDrawingCurrentPt = startImgPt
                    } else {
                        if (initialBlock != null) {
                            val stemImg = stemDistancePx / currentDisplayScale
                            val rotHandleScreen = imageToScreenPtr(initialBlock.rotationHandlePoint(stemImg), scale, offset)
                            if ((startPos - rotHandleScreen).getDistance() <= 28.dp.toPx()) {
                                dragMode = CanvasDragMode.ROTATE_BOX
                                rotatePivotScreen = imageToScreenPtr(initialBlock.center(), scale, offset)
                                rotateStartAngleRad = atan2(
                                    (startPos.y - rotatePivotScreen.y).toDouble(),
                                    (startPos.x - rotatePivotScreen.x).toDouble()
                                )
                                rotatingBlockId = initialBlock.id
                            } else {
                                val cornerHitPx = 26.dp.toPx()
                                val corners = initialBlock.worldCorners()
                                for (i in corners.indices) {
                                    val cornerScreen = imageToScreenPtr(corners[i], scale, offset)
                                    if ((startPos - cornerScreen).getDistance() <= cornerHitPx) {
                                        dragMode = when (i) {
                                            0 -> CanvasDragMode.RESIZE_CORNER_0
                                            1 -> CanvasDragMode.RESIZE_CORNER_1
                                            2 -> CanvasDragMode.RESIZE_CORNER_2
                                            else -> CanvasDragMode.RESIZE_CORNER_3
                                        }
                                        break
                                    }
                                }
                            }

                            if (dragMode == CanvasDragMode.NONE && initialBlock.containsPoint(startImgPtUnclamped.x, startImgPtUnclamped.y)) {
                                dragMode = CanvasDragMode.MOVE_BOX
                            }
                        }

                        if (dragMode == CanvasDragMode.NONE) {
                            val clickedBlock = currentBlocks.findLast { it.containsPoint(startImgPtUnclamped.x, startImgPtUnclamped.y) }
                            if (clickedBlock != null) {
                                // Defer selection until single-finger drag or tap-up so a 2-finger pinch
                                // starting over a bubble doesn't pop open the bottom Inspector Card mid-pinch.
                                pendingSelectBlockId = clickedBlock.id
                                initialBlock = clickedBlock
                                dragMode = CanvasDragMode.MOVE_BOX
                            } else {
                                dragMode = CanvasDragMode.PAN
                            }
                        }
                    }

                    activeDragModeUi = dragMode
                    var hasDragged = false
                    var didViewportTransform = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val downPointers = event.changes.filter { it.pressed }
                        if (downPointers.isEmpty()) break

                        if (downPointers.size >= 2) {
                            // Two-finger gesture: Focal Centroid Zoom & Pan
                            val (newScale, newOffset) = computePinchZoomPan(
                                currentScale = scale,
                                currentOffset = offset,
                                zoom = event.calculateZoom(),
                                pan = event.calculatePan(),
                                centroid = event.calculateCentroid(useCurrent = false),
                                canvasW = canvasW,
                                canvasH = canvasH,
                                fitWidth = fitWidth,
                                fitHeight = fitHeight,
                                maxScale = maxZoomScale
                            )
                            scale = newScale
                            offset = newOffset

                            event.changes.forEach { it.consume() }
                            dragMode = CanvasDragMode.NONE
                            pendingSelectBlockId = null
                            activeDragModeUi = CanvasDragMode.NONE
                            activeResizingBlockId = null
                            rotatingBlockId = null
                            liveDrawingStartPt = null
                            liveDrawingCurrentPt = null
                            hasDragged = true
                            didViewportTransform = true
                        } else if (downPointers.size == 1) {
                            val change = downPointers.first()
                            val distFromDown = (change.position - startPos).getDistance()
                            val activeSlop = when (dragMode) {
                                CanvasDragMode.ROTATE_BOX,
                                CanvasDragMode.RESIZE_CORNER_0,
                                CanvasDragMode.RESIZE_CORNER_1,
                                CanvasDragMode.RESIZE_CORNER_2,
                                CanvasDragMode.RESIZE_CORNER_3 -> handleDragSlopPx
                                CanvasDragMode.MOVE_BOX -> boxDragSlopPx
                                else -> 6f
                            }

                            if (!hasDragged && distFromDown > activeSlop) {
                                hasDragged = true
                                val deferredSelectId = pendingSelectBlockId
                                if (deferredSelectId != null) {
                                    currentOnSelectBlock(deferredSelectId)
                                    pendingSelectBlockId = null
                                }
                                if (dragMode == CanvasDragMode.RESIZE_CORNER_0 ||
                                    dragMode == CanvasDragMode.RESIZE_CORNER_1 ||
                                    dragMode == CanvasDragMode.RESIZE_CORNER_2 ||
                                    dragMode == CanvasDragMode.RESIZE_CORNER_3
                                ) {
                                    activeResizingBlockId = initialBlock?.id
                                }
                            }

                            if (hasDragged) {
                                change.consume()
                                val curImgPt = screenToImage(change.position, scale, offset)
                                val curImgPtUnclamped = screenToImageUnclamped(change.position, scale, offset)
                                val capturedInit = initialBlock

                                when (dragMode) {
                                    CanvasDragMode.PAN -> {
                                        if (scale > 1.0f) {
                                            val unClamped = offset + (change.position - change.previousPosition)
                                            offset = clampOffset(unClamped, scale, canvasW, canvasH, fitWidth, fitHeight)
                                            didViewportTransform = true
                                        }
                                    }
                                    CanvasDragMode.ROTATE_BOX -> {
                                        if (capturedInit != null) {
                                            val curAngleRad = atan2(
                                                (change.position.y - rotatePivotScreen.y).toDouble(),
                                                (change.position.x - rotatePivotScreen.x).toDouble()
                                            )
                                            val deltaDeg = ((curAngleRad - rotateStartAngleRad) * 180.0 / PI).toFloat()
                                            currentOnUpdateBlock(capturedInit.rotatedBy(deltaDeg))
                                        }
                                    }
                                    CanvasDragMode.MOVE_BOX -> {
                                        if (capturedInit != null) {
                                            val totalDx = curImgPt.x - startImgPt.x
                                            val totalDy = curImgPt.y - startImgPt.y
                                            currentOnUpdateBlock(capturedInit.moveBy(totalDx, totalDy, imageWidth, imageHeight))
                                        }
                                    }
                                    CanvasDragMode.RESIZE_CORNER_0,
                                    CanvasDragMode.RESIZE_CORNER_1,
                                    CanvasDragMode.RESIZE_CORNER_2,
                                    CanvasDragMode.RESIZE_CORNER_3 -> {
                                        if (capturedInit != null) {
                                            val cornerIdx = when (dragMode) {
                                                CanvasDragMode.RESIZE_CORNER_0 -> 0
                                                CanvasDragMode.RESIZE_CORNER_1 -> 1
                                                CanvasDragMode.RESIZE_CORNER_2 -> 2
                                                else -> 3
                                            }
                                            currentOnUpdateBlock(
                                                capturedInit.resizeCornerOriented(
                                                    cornerIndex = cornerIdx,
                                                    newWorldPt = curImgPtUnclamped,
                                                    boundW = imageWidth,
                                                    boundH = imageHeight
                                                )
                                            )
                                        }
                                    }
                                    CanvasDragMode.DRAW_NEW_BOX -> {
                                        liveDrawingCurrentPt = curImgPt
                                    }
                                    CanvasDragMode.NONE -> {}
                                }
                            }
                        }
                    }

                    val endedInAddMode = dragMode == CanvasDragMode.DRAW_NEW_BOX
                    val drawStart = liveDrawingStartPt
                    val drawEnd = liveDrawingCurrentPt

                    activeDragModeUi = CanvasDragMode.NONE
                    activeResizingBlockId = null
                    rotatingBlockId = null
                    liveDrawingStartPt = null
                    liveDrawingCurrentPt = null

                    val tappedHandleWithoutDrag = dragMode == CanvasDragMode.ROTATE_BOX ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_0 ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_1 ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_2 ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_3

                    if (endedInAddMode) {
                        val rect = if (hasDragged && drawStart != null && drawEnd != null) {
                            val l = min(drawStart.x, drawEnd.x)
                            val t = min(drawStart.y, drawEnd.y)
                            val r = max(drawStart.x, drawEnd.x)
                            val b = max(drawStart.y, drawEnd.y)
                            if (r - l > 20f && b - t > 20f) RectF(l, t, r, b) else null
                        } else {
                            null
                        }
                        if (rect != null) {
                            currentOnAddNewBox(rect)
                        } else {
                            val defaultW = min(imageWidth * 0.30f, 220f).coerceAtLeast(80f).coerceAtMost(imageWidth)
                            val defaultH = min(imageHeight * 0.14f, 110f).coerceAtLeast(50f).coerceAtMost(imageHeight)
                            val l = (startImgPt.x - defaultW / 2f).coerceIn(0f, (imageWidth - defaultW).coerceAtLeast(0f))
                            val t = (startImgPt.y - defaultH / 2f).coerceIn(0f, (imageHeight - defaultH).coerceAtLeast(0f))
                            currentOnAddNewBox(RectF(l, t, l + defaultW, t + defaultH))
                        }
                    } else if (!hasDragged && !tappedHandleWithoutDrag) {
                        val hitBlock = currentBlocks.findLast { it.containsPoint(startImgPtUnclamped.x, startImgPtUnclamped.y) }
                        val now = System.currentTimeMillis()
                        if (hitBlock == null && (now - lastTapTime) < 300L && (firstDown.position - lastTapPos).getDistance() < 40f) {
                            // Double tap: toggle zoom 2.5x to focal point or reset to 1.0x
                            val (targetScale, targetOffset) = computeDoubleTapZoom(
                                currentScale = scale,
                                tapPosition = firstDown.position,
                                canvasW = canvasW,
                                canvasH = canvasH,
                                fitWidth = fitWidth,
                                fitHeight = fitHeight
                            )
                            scale = targetScale
                            offset = targetOffset
                            didViewportTransform = true
                            lastTapTime = 0L
                        } else {
                            lastTapTime = now
                            lastTapPos = firstDown.position
                            currentOnSelectBlock(hitBlock?.id)
                        }
                    }

                    if (didViewportTransform) {
                        refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                    }
                }
            }
    ) {
        // Layer 1: GPU-transformed base content (image + cached text tiles + staged inpaint mask).
        // Never reads `scale` or `offset` directly inside DrawScope, so pinch-zoom and pan skip
        // both Composition and Canvas Draw recording!
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        ) {
            val canvasW = size.width
            val canvasH = size.height
            if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@Canvas

            val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
            val fitWidth = imageWidth * baseScale
            val fitHeight = imageHeight * baseScale
            val fitLeft = (canvasW - fitWidth) / 2f
            val fitTop = (canvasH - fitHeight) / 2f
            val desiredTileScale = max(2.2f, baseScale * 1.5f).coerceAtMost(3.0f)

            drawIntoCanvas { canvas ->
                val nativeCanvas = canvas.nativeCanvas
                nativeCanvas.save()
                nativeCanvas.translate(fitLeft, fitTop)
                nativeCanvas.scale(baseScale, baseScale)

                // 1. Draw Background Bitmap (Original when showOriginal or in eyedropper mode, otherwise Inpainted)
                val sourceImageBitmap = if (currentShowOriginal || currentIsEyedropperActive) (originalBitmap ?: inpaintedBitmap) else inpaintedBitmap
                val nativeBitmap = sourceImageBitmap.asAndroidBitmap()
                val bitmapPaint = if (useMacroPixelBitmap) macroPixelPaint else null
                nativeCanvas.drawBitmap(nativeBitmap, 0f, 0f, bitmapPaint)

                // 2. Render Text Blocks using cached supersampled tiles during pan/zoom/move/rotate,
                // upgrading to crisp vector draw on settled extreme zoom or live corner resize.
                val hideBlocksForInpaint = currentIsInpaintMode &&
                    currentInpaintTextOverlayMode == InpaintTextOverlayMode.HIDDEN
                if ((!currentShowOriginal || currentIsEyedropperActive) && !hideBlocksForInpaint) {
                    val overlayAlpha = when {
                        currentIsEyedropperActive -> 45
                        currentIsInpaintMode && currentInpaintTextOverlayMode == InpaintTextOverlayMode.DIMMED -> 88
                        else -> 255
                    }
                    blockRenderCache.pruneToActiveBlocks(blocks)
                    val resizingBlockId = activeResizingBlockId
                    val settledSpec = settledHighZoomSpec

                    for (block in blocks) {
                        val b = block.bounds
                        if (b.width() <= 0f || b.height() <= 0f) continue

                        val entry = blockRenderCache.getOrComputeLayout(
                            block = block,
                            languageDetector = languageDetector,
                            fontManager = fontManager,
                            layoutEngine = layoutEngine,
                            defaultRenderConfig = currentDefaultRenderConfig
                        )

                        val hasText = entry.textToRender.isNotBlank()
                        if (!hasText && block.customBgColor == null) continue

                        val isResizingThis = resizingBlockId == block.id || currentLiveEditBlockId == block.id
                        if (!isResizingThis) {
                            blockRenderCache.ensureTileBaked(
                                block = block,
                                entry = entry,
                                desiredTileScale = desiredTileScale,
                                defaultRenderConfig = currentDefaultRenderConfig,
                                fillPaint = fillPaint,
                                strokePaint = strokePaint,
                                bgFillPaint = bgFillPaint,
                                drawScratch = textDrawScratch,
                                localBoundsScratch = localBoundsScratch
                            )
                        }

                        val tileBmp = entry.tileBitmap
                        val hasValidTile = !isResizingThis &&
                            entry.hasBakedTile &&
                            tileBmp != null &&
                            !tileBmp.isRecycled

                        val drawAsVector = shouldDrawBlockAsCrispVector(
                            block = block,
                            settledSpec = settledSpec,
                            tileScale = entry.tileScale,
                            hasValidTile = hasValidTile,
                            isActivelyResizing = isResizingThis
                        )

                        if (abs(block.angle) > 0.01f) {
                            nativeCanvas.save()
                            nativeCanvas.rotate(block.angle, b.centerX(), b.centerY())
                        }

                        if (!drawAsVector && tileBmp != null) {
                            tileBitmapPaint.alpha = overlayAlpha
                            tileDstRect.set(
                                b.left - entry.tilePadX,
                                b.top - entry.tilePadY,
                                b.left - entry.tilePadX + tileBmp.width / entry.tileScale,
                                b.top - entry.tilePadY + tileBmp.height / entry.tileScale
                            )
                            nativeCanvas.drawBitmap(tileBmp, null, tileDstRect, tileBitmapPaint)
                        } else {
                            if (block.customBgColor != null) {
                                val effectiveBgColor = if (overlayAlpha < 255) {
                                    (block.customBgColor and 0x00FFFFFF) or (overlayAlpha shl 24)
                                } else {
                                    block.customBgColor
                                }
                                MangaTextDrawHelper.drawBlockBackgroundFill(nativeCanvas, b, effectiveBgColor, bgFillPaint)
                            }

                            if (hasText && entry.layoutResult.lines.isNotEmpty()) {
                                fillPaint.typeface = entry.typeface
                                strokePaint.typeface = entry.typeface

                                val blockTextColor = block.getEffectiveTextColor()
                                val blockStrokeColor = block.getEffectiveStrokeColor(blockTextColor)
                                fillPaint.color = blockTextColor
                                strokePaint.color = blockStrokeColor

                                fillPaint.alpha = overlayAlpha
                                strokePaint.alpha = overlayAlpha

                                val layoutResult = entry.layoutResult
                                val fontSize = layoutResult.fontSize
                                val paintLetterSpacing = if (entry.isEffectiveVertical || entry.customFlowMode == TextFlowMode.CASCADE) 0f else layoutResult.letterSpacing
                                fillPaint.textSize = fontSize
                                strokePaint.textSize = fontSize
                                fillPaint.letterSpacing = paintLetterSpacing
                                strokePaint.letterSpacing = paintLetterSpacing
                                strokePaint.strokeWidth = TextBlock.computeEffectiveStrokeWidth(
                                    fontSize,
                                    block.effectiveOutlineWidthRatio(currentDefaultRenderConfig)
                                )

                                if (entry.isEffectiveVertical) {
                                    MangaTextDrawHelper.drawVerticalText(
                                        canvas = nativeCanvas,
                                        layoutResult = layoutResult,
                                        bounds = b,
                                        textPaint = fillPaint,
                                        strokePaint = strokePaint,
                                        disableFontBorder = !block.isOutlineEnabled,
                                        fontFallback = entry.fontFallback,
                                        scratch = textDrawScratch
                                    )
                                } else {
                                    MangaTextDrawHelper.drawHorizontalText(
                                        canvas = nativeCanvas,
                                        layoutResult = layoutResult,
                                        bounds = b,
                                        textPaint = fillPaint,
                                        strokePaint = strokePaint,
                                        alignment = block.customAlignment,
                                        disableFontBorder = !block.isOutlineEnabled,
                                        fontFallback = entry.fontFallback,
                                        scratch = textDrawScratch
                                    )
                                }
                            }
                        }

                        if (abs(block.angle) > 0.01f) {
                            nativeCanvas.restore()
                        }
                    }
                }

                // 2b. Staged brush mask overlay in Inpaint Mode
                if (currentIsInpaintMode && !currentShowOriginal) {
                    val maskTintColor = when (currentInpaintOperation) {
                        InpaintOperation.AI_CLEAN -> android.graphics.Color.rgb(229, 57, 53)
                        InpaintOperation.RESTORE_ORIGINAL -> android.graphics.Color.rgb(0, 172, 193)
                    }
                    val cachedMaskBmp = stagedMaskCache.getOrRebuild(
                        strokes = currentStagedMaskStrokes,
                        tintColor = maskTintColor,
                        imageWidth = imageWidth.toInt(),
                        imageHeight = imageHeight.toInt(),
                        scratchPath = liveStrokePathScratch,
                        scratchPaint = liveStrokePaintScratch
                    )

                    if (liveMaskPoints.isEmpty()) {
                        if (cachedMaskBmp != null && !cachedMaskBmp.isRecycled) {
                            stagedMaskDstRect.set(
                                stagedMaskCache.boundsLeft,
                                stagedMaskCache.boundsTop,
                                stagedMaskCache.boundsRight,
                                stagedMaskCache.boundsBottom
                            )
                            nativeCanvas.drawBitmap(cachedMaskBmp, null, stagedMaskDstRect, maskLayerPaint)
                        }
                    } else {
                        val activeStroke = StagedMaskStroke(
                            points = liveMaskPoints.toList(),
                            radiusPx = currentBrushRadiusPx,
                            isEraser = currentIsInpaintEraser
                        )
                        singleLiveStrokeBuffer.clear()
                        singleLiveStrokeBuffer.add(activeStroke)
                        val liveBounds = InpaintTouchUpHelper.computeDirtyStrokeBounds(
                            strokes = singleLiveStrokeBuffer,
                            imageWidth = imageWidth.toInt(),
                            imageHeight = imageHeight.toInt(),
                            extraPaddingPx = 8
                        )
                        val dirtyLeft = when {
                            cachedMaskBmp != null && liveBounds != null -> min(stagedMaskCache.boundsLeft, liveBounds.left.toFloat())
                            cachedMaskBmp != null -> stagedMaskCache.boundsLeft
                            liveBounds != null -> liveBounds.left.toFloat()
                            else -> 0f
                        }
                        val dirtyTop = when {
                            cachedMaskBmp != null && liveBounds != null -> min(stagedMaskCache.boundsTop, liveBounds.top.toFloat())
                            cachedMaskBmp != null -> stagedMaskCache.boundsTop
                            liveBounds != null -> liveBounds.top.toFloat()
                            else -> 0f
                        }
                        val dirtyRight = when {
                            cachedMaskBmp != null && liveBounds != null -> max(stagedMaskCache.boundsRight, liveBounds.right.toFloat())
                            cachedMaskBmp != null -> stagedMaskCache.boundsRight
                            liveBounds != null -> liveBounds.right.toFloat()
                            else -> 0f
                        }
                        val dirtyBottom = when {
                            cachedMaskBmp != null && liveBounds != null -> max(stagedMaskCache.boundsBottom, liveBounds.bottom.toFloat())
                            cachedMaskBmp != null -> stagedMaskCache.boundsBottom
                            liveBounds != null -> liveBounds.bottom.toFloat()
                            else -> 0f
                        }
                        if (dirtyRight > dirtyLeft && dirtyBottom > dirtyTop) {
                            val saveCount = nativeCanvas.saveLayer(
                                dirtyLeft,
                                dirtyTop,
                                dirtyRight,
                                dirtyBottom,
                                maskLayerPaint
                            )
                            if (cachedMaskBmp != null && !cachedMaskBmp.isRecycled) {
                                stagedMaskDstRect.set(
                                    stagedMaskCache.boundsLeft,
                                    stagedMaskCache.boundsTop,
                                    stagedMaskCache.boundsRight,
                                    stagedMaskCache.boundsBottom
                                )
                                nativeCanvas.drawBitmap(cachedMaskBmp, null, stagedMaskDstRect, opaqueMaskPaint)
                            }
                            InpaintTouchUpHelper.drawStrokesToCanvas(
                                canvas = nativeCanvas,
                                strokes = singleLiveStrokeBuffer,
                                originX = 0f,
                                originY = 0f,
                                paintColor = maskTintColor,
                                useClearEraser = true,
                                scratchPath = liveStrokePathScratch,
                                scratchPaint = liveStrokePaintScratch
                            )
                            nativeCanvas.restoreToCount(saveCount)
                        }
                    }
                }

                nativeCanvas.restore()
            }
        }

        // Layer 2: Lightweight interactive overlay (at most 1 selected block's handles,
        // live new box preview, brush cursor ring, eyedropper loupe) in screen-space dp.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val canvasW = size.width
            val canvasH = size.height
            if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@Canvas

            val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
            val fitWidth = imageWidth * baseScale
            val fitHeight = imageHeight * baseScale
            val currentDisplayScale = baseScale * scale

            val centerX = canvasW / 2f + offset.x
            val centerY = canvasH / 2f + offset.y
            val imgLeft = centerX - (fitWidth * scale) / 2f
            val imgTop = centerY - (fitHeight * scale) / 2f

            val hideBlocksForInpaint = currentIsInpaintMode &&
                currentInpaintTextOverlayMode == InpaintTextOverlayMode.HIDDEN
            val selectedBlock = if (!currentIsPaintStyleMode &&
                selectedBlockId != null &&
                (!currentShowOriginal || currentIsEyedropperActive) &&
                !hideBlocksForInpaint
            ) {
                blocks.find { it.id == selectedBlockId }
            } else {
                null
            }
            val paintSourceOverlayBlock = if (currentIsPaintStyleMode &&
                currentPaintSourceBlockId != null &&
                !currentShowOriginal
            ) {
                blocks.find { it.id == currentPaintSourceBlockId }
            } else {
                null
            }
            val currentFlashAlpha = paintFlashAlpha.value
            val paintedFlashBlock = if (currentIsPaintStyleMode &&
                lastPaintedBlockId != null &&
                currentFlashAlpha > 0.01f &&
                !currentShowOriginal
            ) {
                blocks.find { it.id == lastPaintedBlockId }
            } else {
                null
            }
            val showNewBoxPreview = activeDragModeUi == CanvasDragMode.DRAW_NEW_BOX &&
                liveDrawingStartPt != null && liveDrawingCurrentPt != null
            val showBrushCursor = currentIsInpaintMode && !currentShowOriginal && brushCursorImgPt != null
            val showLoupe = currentIsEyedropperActive &&
                eyedropperScreenPos != null && eyedropperImgPt != null && sampledColorInt != null

            if (selectedBlock == null &&
                paintSourceOverlayBlock == null &&
                paintedFlashBlock == null &&
                !showNewBoxPreview &&
                !showBrushCursor &&
                !showLoupe
            ) {
                return@Canvas
            }

            drawIntoCanvas { canvas ->
                val nativeCanvas = canvas.nativeCanvas
                nativeCanvas.save()
                nativeCanvas.translate(imgLeft, imgTop)
                nativeCanvas.scale(currentDisplayScale, currentDisplayScale)

                // 3. Selection Box & High-Visibility Handles (only for the 1 selected block)
                if (selectedBlock != null && selectedBlock.bounds.width() > 0f && selectedBlock.bounds.height() > 0f) {
                    val b = selectedBlock.bounds
                    if (abs(selectedBlock.angle) > 0.01f) {
                        nativeCanvas.save()
                        nativeCanvas.rotate(selectedBlock.angle, b.centerX(), b.centerY())
                    }

                    val strokeWInImg = 2.5.dp.toPx() / currentDisplayScale
                    borderPaint.strokeWidth = strokeWInImg

                    nativeCanvas.drawRect(b.left, b.top, b.right, b.bottom, bgHighlightPaint)
                    nativeCanvas.drawRect(b.left, b.top, b.right, b.bottom, borderPaint)

                    val handleRadius = 8.dp.toPx() / currentDisplayScale
                    handleBorderPaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale

                    cornerXs[0] = b.left; cornerYs[0] = b.top
                    cornerXs[1] = b.right; cornerYs[1] = b.top
                    cornerXs[2] = b.right; cornerYs[2] = b.bottom
                    cornerXs[3] = b.left; cornerYs[3] = b.bottom
                    val shadowOffset = 1.5f / currentDisplayScale
                    val shadowRadius = handleRadius + 1f / currentDisplayScale
                    for (ci in 0 until 4) {
                        val cxCorner = cornerXs[ci]
                        val cyCorner = cornerYs[ci]
                        nativeCanvas.drawCircle(cxCorner, cyCorner + shadowOffset, shadowRadius, shadowPaint)
                        nativeCanvas.drawCircle(cxCorner, cyCorner, handleRadius, handleFillPaint)
                        nativeCanvas.drawCircle(cxCorner, cyCorner, handleRadius, handleBorderPaint)
                    }

                    val stemImg = 32.dp.toPx() / currentDisplayScale
                    val knobRadiusImg = 12.dp.toPx() / currentDisplayScale
                    val topMidX = b.centerX()
                    val topY = b.top
                    val knobY = topY - stemImg
                    val isRotatingThis = activeDragModeUi == CanvasDragMode.ROTATE_BOX && selectedBlock.id == rotatingBlockId

                    stemShadowPaint.strokeWidth = 4.dp.toPx() / currentDisplayScale
                    stemLinePaint.color = if (isRotatingThis) android.graphics.Color.rgb(255, 171, 0) else android.graphics.Color.rgb(255, 152, 0)
                    stemLinePaint.strokeWidth = 2.dp.toPx() / currentDisplayScale
                    nativeCanvas.drawLine(topMidX, topY, topMidX, knobY, stemShadowPaint)
                    nativeCanvas.drawLine(topMidX, topY, topMidX, knobY, stemLinePaint)

                    if (isRotatingThis) {
                        guidePaint.strokeWidth = 1.5.dp.toPx() / currentDisplayScale
                        if (abs(overlayScratch.lastGuideDashScale - currentDisplayScale) > 0.001f || overlayScratch.cachedGuideDashEffect == null) {
                            overlayScratch.lastGuideDashScale = currentDisplayScale
                            overlayScratch.cachedGuideDashEffect = android.graphics.DashPathEffect(
                                floatArrayOf(8f / currentDisplayScale, 6f / currentDisplayScale),
                                0f
                            )
                        }
                        guidePaint.pathEffect = overlayScratch.cachedGuideDashEffect
                        nativeCanvas.drawCircle(b.centerX(), b.centerY(), 4.dp.toPx() / currentDisplayScale, centerDotPaint)
                        nativeCanvas.drawLine(b.centerX(), b.centerY(), topMidX, topY, guidePaint)
                    }

                    nativeCanvas.drawCircle(topMidX, knobY + 1.5f / currentDisplayScale, knobRadiusImg + 1.5f / currentDisplayScale, shadowPaint)
                    val activeKnobFillPaint = if (isRotatingThis) activeRotateKnobFillPaint else handleFillPaint
                    nativeCanvas.drawCircle(topMidX, knobY, knobRadiusImg, activeKnobFillPaint)
                    nativeCanvas.drawCircle(topMidX, knobY, knobRadiusImg, handleBorderPaint)

                    val glyphR = 5.5.dp.toPx() / currentDisplayScale
                    val glyphColorInt = if (isRotatingThis) android.graphics.Color.WHITE else android.graphics.Color.rgb(230, 81, 0)
                    rotateArcPaint.color = glyphColorInt
                    rotateArcPaint.strokeWidth = 1.8.dp.toPx() / currentDisplayScale
                    rotateArcRect.set(topMidX - glyphR, knobY - glyphR, topMidX + glyphR, knobY + glyphR)
                    nativeCanvas.drawArc(
                        rotateArcRect,
                        -55f,
                        265f,
                        false,
                        rotateArcPaint
                    )
                    val tipRad = (-55.0) * PI / 180.0
                    val tipX = topMidX + (glyphR * cos(tipRad)).toFloat()
                    val tipY = knobY + (glyphR * sin(tipRad)).toFloat()
                    val pxUnit = 1f / currentDisplayScale
                    rotateTipArrowPaint.color = glyphColorInt
                    val dp = context.resources.displayMetrics.density * pxUnit
                    rotateArrowPath.reset()
                    rotateArrowPath.moveTo(tipX + 2.5f * dp, tipY + 1f * dp)
                    rotateArrowPath.lineTo(tipX - 2.5f * dp, tipY + 2f * dp)
                    rotateArrowPath.lineTo(tipX + 0.5f * dp, tipY - 3f * dp)
                    rotateArrowPath.close()
                    nativeCanvas.drawPath(rotateArrowPath, rotateTipArrowPaint)

                    if (abs(selectedBlock.angle) > 0.01f) {
                        nativeCanvas.restore()
                    }
                }

                // 3b. Paint Style source indicator (dashed cyan outline, no resize/rotate handles)
                if (paintSourceOverlayBlock != null &&
                    paintSourceOverlayBlock.bounds.width() > 0f &&
                    paintSourceOverlayBlock.bounds.height() > 0f
                ) {
                    val sb = paintSourceOverlayBlock.bounds
                    if (abs(paintSourceOverlayBlock.angle) > 0.01f) {
                        nativeCanvas.save()
                        nativeCanvas.rotate(paintSourceOverlayBlock.angle, sb.centerX(), sb.centerY())
                    }
                    paintSourceBorderPaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale
                    if (abs(overlayScratch.lastNewBoxDashScale - currentDisplayScale) > 0.001f || overlayScratch.cachedNewBoxDashEffect == null) {
                        overlayScratch.lastNewBoxDashScale = currentDisplayScale
                        overlayScratch.cachedNewBoxDashEffect = android.graphics.DashPathEffect(
                            floatArrayOf(15f / currentDisplayScale, 10f / currentDisplayScale),
                            0f
                        )
                    }
                    paintSourceBorderPaint.pathEffect = overlayScratch.cachedNewBoxDashEffect
                    nativeCanvas.drawRect(sb.left, sb.top, sb.right, sb.bottom, paintSourceFillPaint)
                    nativeCanvas.drawRect(sb.left, sb.top, sb.right, sb.bottom, paintSourceBorderPaint)
                    if (abs(paintSourceOverlayBlock.angle) > 0.01f) {
                        nativeCanvas.restore()
                    }
                }

                // 3c. Paint Style target flash highlight fading out smoothly after apply
                if (paintedFlashBlock != null &&
                    paintedFlashBlock.bounds.width() > 0f &&
                    paintedFlashBlock.bounds.height() > 0f
                ) {
                    val pb = paintedFlashBlock.bounds
                    if (abs(paintedFlashBlock.angle) > 0.01f) {
                        nativeCanvas.save()
                        nativeCanvas.rotate(paintedFlashBlock.angle, pb.centerX(), pb.centerY())
                    }
                    val fillA = (currentFlashAlpha * 95f).toInt().coerceIn(0, 255)
                    val borderA = (currentFlashAlpha * 240f).toInt().coerceIn(0, 255)
                    paintFlashFillPaint.color = android.graphics.Color.argb(fillA, 76, 175, 80)
                    paintFlashBorderPaint.color = android.graphics.Color.argb(borderA, 76, 175, 80)
                    paintFlashBorderPaint.strokeWidth = 3.dp.toPx() / currentDisplayScale
                    nativeCanvas.drawRect(pb.left, pb.top, pb.right, pb.bottom, paintFlashFillPaint)
                    nativeCanvas.drawRect(pb.left, pb.top, pb.right, pb.bottom, paintFlashBorderPaint)
                    if (abs(paintedFlashBlock.angle) > 0.01f) {
                        nativeCanvas.restore()
                    }
                }

                // Live dashed preview rectangle while drawing a new manual text box
                if (showNewBoxPreview) {
                    val p1 = liveDrawingStartPt!!
                    val p2 = liveDrawingCurrentPt!!
                    newBoxDrawRect.set(min(p1.x, p2.x), min(p1.y, p2.y), max(p1.x, p2.x), max(p1.y, p2.y))
                    newBoxStrokePaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale
                    if (abs(overlayScratch.lastNewBoxDashScale - currentDisplayScale) > 0.001f || overlayScratch.cachedNewBoxDashEffect == null) {
                        overlayScratch.lastNewBoxDashScale = currentDisplayScale
                        overlayScratch.cachedNewBoxDashEffect = android.graphics.DashPathEffect(
                            floatArrayOf(15f / currentDisplayScale, 10f / currentDisplayScale),
                            0f
                        )
                    }
                    newBoxStrokePaint.pathEffect = overlayScratch.cachedNewBoxDashEffect
                    nativeCanvas.drawRect(newBoxDrawRect, newBoxFillPaint)
                    nativeCanvas.drawRect(newBoxDrawRect, newBoxStrokePaint)
                }

                // Live brush cursor ring for Inpaint Mode
                if (showBrushCursor) {
                    val cursorPt = brushCursorImgPt!!
                    val strokePx = 2.dp.toPx() / currentDisplayScale
                    brushRingInnerPaint.strokeWidth = strokePx * 1.8f
                    brushRingOuterPaint.strokeWidth = strokePx
                    nativeCanvas.drawCircle(cursorPt.x, cursorPt.y, currentBrushRadiusPx, brushRingInnerPaint)
                    nativeCanvas.drawCircle(cursorPt.x, cursorPt.y, currentBrushRadiusPx, brushRingOuterPaint)
                }

                nativeCanvas.restore()

                // Upright screen-space degree pill above rotation knob while dragging ROTATE_BOX
                if (selectedBlock != null && activeDragModeUi == CanvasDragMode.ROTATE_BOX && rotatingBlockId == selectedBlock.id) {
                    val stemImg = 32.dp.toPx() / currentDisplayScale
                    val knobImg = selectedBlock.rotationHandlePoint(stemImg)
                    val knobScrX = imgLeft + knobImg.x * currentDisplayScale
                    val knobScrY = imgTop + knobImg.y * currentDisplayScale
                    val angleInt = selectedBlock.angle.roundToInt()
                    if (angleInt != overlayScratch.lastAnglePillValue) {
                        overlayScratch.lastAnglePillValue = angleInt
                        overlayScratch.lastAnglePillLabel = "${angleInt}°"
                    }
                    val label = overlayScratch.lastAnglePillLabel
                    pillTextPaint.textSize = 12.dp.toPx()
                    val padX = 8.dp.toPx()
                    val padY = 4.dp.toPx()
                    val textW = pillTextPaint.measureText(label)
                    pillTextPaint.getFontMetrics(pillFontMetrics)
                    val textH = pillFontMetrics.descent - pillFontMetrics.ascent
                    val knobRadPx = 12.dp.toPx()
                    val pillCy = (knobScrY - knobRadPx - 18.dp.toPx()).coerceAtLeast(textH)
                    pillRect.set(
                        knobScrX - textW / 2f - padX,
                        pillCy - textH / 2f - padY,
                        knobScrX + textW / 2f + padX,
                        pillCy + textH / 2f + padY
                    )
                    nativeCanvas.drawRoundRect(pillRect, 8.dp.toPx(), 8.dp.toPx(), pillBgPaint)
                    val baseline = pillCy - (pillFontMetrics.ascent + pillFontMetrics.descent) / 2f
                    nativeCanvas.drawText(label, knobScrX, baseline, pillTextPaint)
                }

                // 4. Magnifier Loupe when Eyedropper mode is active
                if (showLoupe) {
                    val scrPos = eyedropperScreenPos!!
                    val imgPt = eyedropperImgPt!!
                    val sampleCol = sampledColorInt!!

                    val loupeRadius = 135f
                    val loupeY = if (scrPos.y - 210f < loupeRadius + 30f) {
                        scrPos.y + 210f
                    } else {
                        scrPos.y - 210f
                    }
                    val loupeCenter = Offset(scrPos.x.coerceIn(loupeRadius + 24f, canvasW - loupeRadius - 24f), loupeY)

                    nativeCanvas.save()
                    loupeClipPath.reset()
                    loupeClipPath.addCircle(loupeCenter.x, loupeCenter.y, loupeRadius, android.graphics.Path.Direction.CW)
                    nativeCanvas.clipPath(loupeClipPath)

                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius, bgLoupePaint)

                    val zoomFactor = 6.0f
                    nativeCanvas.translate(loupeCenter.x, loupeCenter.y)
                    nativeCanvas.scale(zoomFactor, zoomFactor)
                    nativeCanvas.translate(-imgPt.x, -imgPt.y)

                    nativeCanvas.drawBitmap(sampleSourceBitmap, 0f, 0f, null)
                    nativeCanvas.restore()

                    ringPaint.color = sampleCol
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius, ringPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius + 7f, ringBorderPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius - 7f, ringBorderPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius + 9f, ringShadowPaint)

                    val chSize = 18f
                    nativeCanvas.drawLine(loupeCenter.x - chSize, loupeCenter.y, loupeCenter.x + chSize, loupeCenter.y, crossPaint)
                    nativeCanvas.drawLine(loupeCenter.x, loupeCenter.y - chSize, loupeCenter.x, loupeCenter.y + chSize, crossPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, 4f, crossPaint)

                    val maskedColor = 0xFFFFFF and sampleCol
                    if (maskedColor != overlayScratch.lastLoupeColor) {
                        overlayScratch.lastLoupeColor = maskedColor
                        overlayScratch.lastLoupeHexLabel = String.format(Locale.US, "#%06X", maskedColor)
                    }
                    loupeTagRect.set(loupeCenter.x - 75f, loupeCenter.y + loupeRadius + 10f, loupeCenter.x + 75f, loupeCenter.y + loupeRadius + 52f)
                    nativeCanvas.drawRoundRect(loupeTagRect, 16f, 16f, loupeTextBgPaint)
                    nativeCanvas.drawText(overlayScratch.lastLoupeHexLabel, loupeCenter.x, loupeCenter.y + loupeRadius + 41f, loupeTextPaint)
                }
            }
        }

        EditorZoomBadge(
            scaleProvider = { scale },
            visibleProvider = { !isEyedropperActive },
            onResetZoom = {
                scale = 1f
                offset = Offset.Zero
                settledHighZoomSpec = SettledHighZoomSpec()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
        )
    }
}

@Composable
internal fun EditorZoomBadge(
    scaleProvider: () -> Float,
    visibleProvider: () -> Boolean,
    onResetZoom: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shouldShow by remember {
        derivedStateOf { visibleProvider() && scaleProvider() > 1.05f }
    }
    if (!shouldShow) return

    val labelTenths by remember {
        derivedStateOf { (scaleProvider() * 10f).roundToInt() }
    }
    Surface(
        onClick = onResetZoom,
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC1C1C1E),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = formatZoomBadgeLabel(labelTenths),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

internal fun formatZoomBadgeLabel(tenthScale: Int): String {
    val safe = tenthScale.coerceAtLeast(0)
    val whole = safe / 10
    val frac = safe % 10
    return "$whole.$frac×"
}

internal fun computeDoubleTapZoom(
    currentScale: Float,
    tapPosition: Offset,
    canvasW: Float,
    canvasH: Float,
    fitWidth: Float,
    fitHeight: Float,
    targetZoomScale: Float = 2.5f
): Pair<Float, Offset> {
    if (currentScale > 1.05f) {
        return 1.0f to Offset.Zero
    }
    val center = Offset(canvasW / 2f, canvasH / 2f)
    val tapFromCenter = tapPosition - center
    val targetOffset = -tapFromCenter * (targetZoomScale - 1f)
    return targetZoomScale to clampCanvasOffset(
        off = targetOffset,
        scale = targetZoomScale,
        viewW = canvasW,
        viewH = canvasH,
        fitW = fitWidth,
        fitH = fitHeight
    )
}

internal fun maxEditorZoomScale(baseScale: Float): Float {
    // Target ~24 screen px per image px for precise brushwork across small crops and tall webtoons.
    return (24f / baseScale.coerceAtLeast(0.05f)).coerceIn(16.0f, 64.0f)
}

internal fun clampCanvasOffset(
    off: Offset,
    scale: Float,
    viewW: Float,
    viewH: Float,
    fitW: Float,
    fitH: Float
): Offset {
    val maxOffsetX = max(0f, (fitW * scale - viewW) / 2f)
    val maxOffsetY = max(0f, (fitH * scale - viewH) / 2f)
    return Offset(
        x = off.x.coerceIn(-maxOffsetX, maxOffsetX),
        y = off.y.coerceIn(-maxOffsetY, maxOffsetY)
    )
}

internal fun computePinchZoomPan(
    currentScale: Float,
    currentOffset: Offset,
    zoom: Float,
    pan: Offset,
    centroid: Offset,
    canvasW: Float,
    canvasH: Float,
    fitWidth: Float,
    fitHeight: Float,
    maxScale: Float
): Pair<Float, Offset> {
    val newScale = (currentScale * zoom).coerceIn(1.0f, maxScale)
    val center = Offset(canvasW / 2f, canvasH / 2f)
    val centroidFromCenter = centroid - center
    val scaleFactor = newScale / currentScale
    val unclamped = (currentOffset - centroidFromCenter) * scaleFactor + centroidFromCenter + pan
    return newScale to clampCanvasOffset(unclamped, newScale, canvasW, canvasH, fitWidth, fitHeight)
}

/**
 * Keeps zoomed display magnification and viewport-center focal coordinates stable when
 * editor chrome (`topBar` / `bottomBar` in `Scaffold`) resizes the canvas viewport.
 */
internal fun adjustZoomPanForViewportResize(
    currentScale: Float,
    currentOffset: Offset,
    oldCanvasW: Float,
    oldCanvasH: Float,
    newCanvasW: Float,
    newCanvasH: Float,
    imageWidth: Float,
    imageHeight: Float
): Pair<Float, Offset> {
    if (oldCanvasW <= 0f || oldCanvasH <= 0f ||
        newCanvasW <= 0f || newCanvasH <= 0f ||
        imageWidth <= 0f || imageHeight <= 0f
    ) {
        return currentScale to currentOffset
    }
    if (currentScale <= 1.001f) {
        return 1.0f to Offset.Zero
    }
    val oldBaseScale = min(oldCanvasW / imageWidth, oldCanvasH / imageHeight)
    val newBaseScale = min(newCanvasW / imageWidth, newCanvasH / imageHeight)
    if (oldBaseScale <= 0f || newBaseScale <= 0f) {
        return currentScale to currentOffset
    }

    val prevDisplayScale = oldBaseScale * currentScale
    val maxScale = maxEditorZoomScale(newBaseScale)
    val newScale = (prevDisplayScale / newBaseScale).coerceIn(1.0f, maxScale)
    val newDisplayScale = newBaseScale * newScale
    val offsetRatio = newDisplayScale / prevDisplayScale
    val scaledOffset = Offset(currentOffset.x * offsetRatio, currentOffset.y * offsetRatio)
    val newFitWidth = imageWidth * newBaseScale
    val newFitHeight = imageHeight * newBaseScale
    val clampedOffset = clampCanvasOffset(
        off = scaledOffset,
        scale = newScale,
        viewW = newCanvasW,
        viewH = newCanvasH,
        fitW = newFitWidth,
        fitH = newFitHeight
    )
    return newScale to clampedOffset
}
