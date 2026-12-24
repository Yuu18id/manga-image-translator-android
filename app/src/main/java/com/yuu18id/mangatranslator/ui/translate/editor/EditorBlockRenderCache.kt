package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Choreographer
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTouchUpHelper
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
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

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

internal class CachedBlockRenderEntry(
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

    fun clearTile(retiredSink: MutableList<Bitmap>? = null): Int {
        val freed = tileBytes
        val oldBmp = tileBitmap
        if (oldBmp != null && !oldBmp.isRecycled) {
            retiredSink?.add(oldBmp)
        }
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

internal fun recycleBitmapsAfterTwoFrames(bitmaps: List<Bitmap>) {
    if (bitmaps.isEmpty()) return
    val doRecycle = {
        for (bmp in bitmaps) {
            if (!bmp.isRecycled) {
                runCatching { bmp.recycle() }
            }
        }
    }
    runCatching {
        val choreographer = Choreographer.getInstance()
        choreographer.postFrameCallback {
            choreographer.postFrameCallback { doRecycle() }
        }
    }.onFailure {
        doRecycle()
    }
}

internal class EditorBlockRenderCache(
    private val maxTileBytes: Int = 20 * 1024 * 1024
) {
    private val entries = LinkedHashMap<Int, CachedBlockRenderEntry>()
    private val retiredBitmaps = ArrayList<Bitmap>()
    private var totalTileBytes: Int = 0
    private var stampCounter: Long = 0L
    private val retainedIds = HashSet<Int>()

    fun nextStamp(): Long = ++stampCounter

    fun drainRetiredBitmaps(): List<Bitmap> {
        if (retiredBitmaps.isEmpty()) return emptyList()
        val copy = ArrayList(retiredBitmaps)
        retiredBitmaps.clear()
        return copy
    }

    fun pruneToActiveBlocks(blocks: List<EditableRenderBlock>) {
        if (entries.isEmpty()) return
        retainedIds.clear()
        for (blk in blocks) retainedIds.add(blk.id)
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (e.key !in retainedIds) {
                totalTileBytes -= e.value.clearTile(retiredBitmaps)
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
            totalTileBytes -= existing.clearTile(retiredBitmaps)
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

        val oldBytes = entry.clearTile(retiredBitmaps)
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
            totalTileBytes -= oldestEntry.clearTile(retiredBitmaps)
        }

        val bmp = try {
            Bitmap.createBitmap(spec.tileWidthPx, spec.tileHeightPx, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return
        }

        val tileCanvas = Canvas(bmp)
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

    fun clear(): List<Bitmap> {
        for (entry in entries.values) {
            entry.clearTile(retiredBitmaps)
        }
        entries.clear()
        totalTileBytes = 0
        return drainRetiredBitmaps()
    }
}

internal class StagedMaskBitmapCache {
    private var cachedStrokes: List<StagedMaskStroke> = emptyList()
    private var cachedTintColor: Int = 0
    private var cachedImageW: Int = 0
    private var cachedImageH: Int = 0
    private val retiredBitmaps = ArrayList<Bitmap>()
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

    fun drainRetiredBitmaps(): List<Bitmap> {
        if (retiredBitmaps.isEmpty()) return emptyList()
        val copy = ArrayList(retiredBitmaps)
        retiredBitmaps.clear()
        return copy
    }

    private fun retireCurrentBitmap() {
        val prev = bitmap
        if (prev != null && !prev.isRecycled) {
            retiredBitmaps.add(prev)
        }
        bitmap = null
    }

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

        val canvas = Canvas(nextBmp)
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

        retireCurrentBitmap()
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

    fun clear(): List<Bitmap> {
        cachedStrokes = emptyList()
        retireCurrentBitmap()
        return drainRetiredBitmaps()
    }
}

private val EDITOR_CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)

internal enum class CanvasDragMode {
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

