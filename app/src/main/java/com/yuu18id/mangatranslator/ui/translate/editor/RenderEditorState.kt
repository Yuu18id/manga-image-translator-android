package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import androidx.compose.runtime.Immutable
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class StyleApplyScope {
    ALL_OTHER,
    SAME_FONT,
    HORIZONTAL_ONLY
}

enum class RenderEditorBackOutcome {
    IGNORE_BUSY,
    EXIT_INPAINT_MODE,
    EXIT_PAINT_STYLE_MODE,
    EXIT_EYEDROPPER_MODE,
    CONFIRM_DISCARD,
    DISMISS_CLEAN
}

fun resolveRenderEditorBackOutcome(
    isApplyingInpaint: Boolean,
    isInpaintMode: Boolean,
    isPaintStyleActive: Boolean,
    isEyedropperActive: Boolean,
    hasUnsavedChanges: Boolean
): RenderEditorBackOutcome {
    return when {
        isApplyingInpaint -> RenderEditorBackOutcome.IGNORE_BUSY
        isInpaintMode -> RenderEditorBackOutcome.EXIT_INPAINT_MODE
        isPaintStyleActive -> RenderEditorBackOutcome.EXIT_PAINT_STYLE_MODE
        isEyedropperActive -> RenderEditorBackOutcome.EXIT_EYEDROPPER_MODE
        hasUnsavedChanges -> RenderEditorBackOutcome.CONFIRM_DISCARD
        else -> RenderEditorBackOutcome.DISMISS_CLEAN
    }
}

@Immutable
data class StyleApplyOptions(
    val outlineSize: Boolean = true,
    val outlineEnabled: Boolean = false,
    val lineSpacing: Boolean = true,
    val letterSpacing: Boolean = true,
    val hyphenWrap: Boolean = true,
    val fontAndStyle: Boolean = false,
    val alignment: Boolean = false,
    val colors: Boolean = false,
    val jitter: Boolean = false,
    val flowMode: Boolean = false
) {
    fun hasAnySelected(): Boolean =
        outlineSize || outlineEnabled || lineSpacing || letterSpacing ||
            hyphenWrap || fontAndStyle || alignment || colors || jitter || flowMode

    companion object {
        /**
         * Defaults for interactive Paint Style mode: copies the full visual style
         * (including colors, font/style, alignment, outline, spacing, hyphen wrap,
         * and SFX flow/jitter) so a single tap visibly clones the source bubble's appearance.
         */
        fun forPaintMode(): StyleApplyOptions = StyleApplyOptions(
            outlineSize = true,
            outlineEnabled = true,
            lineSpacing = true,
            letterSpacing = true,
            hyphenWrap = true,
            fontAndStyle = true,
            alignment = true,
            colors = true,
            jitter = true,
            flowMode = true
        )
    }
}

@Immutable
data class EditableRenderBlock(
    val id: Int,
    val originalText: String,
    val translatedText: String,
    val bounds: RectF,
    val customFontSize: Float? = null,
    val customAlignment: TextAlignment = TextAlignment.CENTER,
    val customFontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
    val customFontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
    val customImportedFontId: String? = null,
    val customTextColor: Int? = null,
    val customBgColor: Int? = null,
    val isOutlineEnabled: Boolean = true,
    val customOutlineColor: Int? = null,
    val customOutlineWidthRatio: Float? = null,
    val customLineSpacingMultiplier: Float? = null,
    val customLetterSpacing: Float? = null,
    val customHyphenWrap: Boolean? = null,
    val customJitterAmount: Float? = null,
    val customJitterSeed: Int? = null,
    val customFlowMode: TextFlowMode? = null,
    val isVertical: Boolean = false,
    val language: Language? = null,
    val fgColor: IntArray = intArrayOf(0, 0, 0),
    val bgColor: IntArray = intArrayOf(255, 255, 255),
    val lines: List<Quadrilateral> = emptyList(),
    val angle: Float = 0f
) {
    fun center(): PointF = PointF(bounds.centerX(), bounds.centerY())

    fun localCorners(): List<PointF> {
        return listOf(
            PointF(bounds.left, bounds.top),
            PointF(bounds.right, bounds.top),
            PointF(bounds.right, bounds.bottom),
            PointF(bounds.left, bounds.bottom)
        )
    }

    fun worldCorners(): List<PointF> {
        val local = localCorners()
        if (abs(angle) <= 0.01f) return local
        val pivot = center()
        return local.map { Quadrilateral.rotatePoint(it, pivot, angle) }
    }

    fun containsPoint(x: Float, y: Float): Boolean {
        val localPt = if (abs(angle) > 0.01f) {
            Quadrilateral.rotatePoint(PointF(x, y), center(), -angle)
        } else {
            PointF(x, y)
        }
        return localPt.x in bounds.left..bounds.right && localPt.y in bounds.top..bounds.bottom
    }

    fun rotationHandlePoint(stemDistanceImg: Float): PointF {
        val unrotated = PointF(bounds.centerX(), bounds.top - stemDistanceImg)
        return if (abs(angle) > 0.01f) {
            Quadrilateral.rotatePoint(unrotated, center(), angle)
        } else {
            unrotated
        }
    }

    fun rotatedBy(deltaDegrees: Float): EditableRenderBlock {
        return copy(angle = Quadrilateral.applyRotationStep(angle, deltaDegrees))
    }

    fun resetRotation(
        boundW: Float = Float.POSITIVE_INFINITY,
        boundH: Float = Float.POSITIVE_INFINITY
    ): EditableRenderBlock {
        if (!boundW.isFinite() || !boundH.isFinite()) {
            return copy(angle = 0f)
        }
        val w = bounds.width().coerceAtMost(boundW)
        val h = bounds.height().coerceAtMost(boundH)
        val clampedLeft = (bounds.centerX() - w * 0.5f).coerceIn(0f, (boundW - w).coerceAtLeast(0f))
        val clampedTop = (bounds.centerY() - h * 0.5f).coerceIn(0f, (boundH - h).coerceAtLeast(0f))
        return copy(
            bounds = RectF(clampedLeft, clampedTop, clampedLeft + w, clampedTop + h),
            angle = 0f
        )
    }

    fun moveBy(dx: Float, dy: Float, boundW: Float, boundH: Float): EditableRenderBlock {
        val w = bounds.width()
        val h = bounds.height()
        val maxLeft = (boundW - w).coerceAtLeast(0f)
        val maxTop = (boundH - h).coerceAtLeast(0f)
        val newLeft = (bounds.left + dx).coerceIn(0f, maxLeft)
        val newTop = (bounds.top + dy).coerceIn(0f, maxTop)
        return copy(bounds = RectF(newLeft, newTop, newLeft + w, newTop + h))
    }

    fun resizeCornerAnchor(cornerIndex: Int, newPt: PointF, boundW: Float, boundH: Float): EditableRenderBlock {
        val minSize = 20f
        var l = bounds.left
        var t = bounds.top
        var r = bounds.right
        var b = bounds.bottom

        when (cornerIndex) {
            0 -> { // Top-Left (Anchor is Bottom-Right)
                l = newPt.x.coerceIn(0f, (r - minSize).coerceAtLeast(0f))
                t = newPt.y.coerceIn(0f, (b - minSize).coerceAtLeast(0f))
            }
            1 -> { // Top-Right (Anchor is Bottom-Left)
                r = newPt.x.coerceIn(kotlin.math.min(l + minSize, boundW), boundW)
                t = newPt.y.coerceIn(0f, (b - minSize).coerceAtLeast(0f))
            }
            2 -> { // Bottom-Right (Anchor is Top-Left)
                r = newPt.x.coerceIn(kotlin.math.min(l + minSize, boundW), boundW)
                b = newPt.y.coerceIn(kotlin.math.min(t + minSize, boundH), boundH)
            }
            3 -> { // Bottom-Left (Anchor is Top-Right)
                l = newPt.x.coerceIn(0f, (r - minSize).coerceAtLeast(0f))
                b = newPt.y.coerceIn(kotlin.math.min(t + minSize, boundH), boundH)
            }
        }
        // When box is resized, reset customFontSize so it auto-fits dynamically to the new box dimensions
        return copy(bounds = RectF(l, t, r, b), customFontSize = null)
    }

    /**
     * Resizes [cornerIndex] from a world-space dragged point [newWorldPt] while pinning the opposite
     * world-space corner and preserving [angle], preventing center drift on rotated textboxes.
     */
    fun resizeCornerOriented(cornerIndex: Int, newWorldPt: PointF, boundW: Float, boundH: Float): EditableRenderBlock {
        if (abs(angle) <= 0.01f) {
            return resizeCornerAnchor(cornerIndex, newWorldPt, boundW, boundH)
        }
        val anchorWorld = worldCorners()[(cornerIndex + 2) % 4]
        val resized = Quadrilateral.computeOrientedResize(
            anchor = anchorWorld,
            newWorldPt = newWorldPt,
            angleDegrees = angle,
            cornerIndex = cornerIndex,
            minSize = 20f,
            boundW = boundW,
            boundH = boundH
        )
        val newCenterX = anchorWorld.x + (resized.stepU.x + resized.stepV.x) * 0.5f
        val newCenterY = anchorWorld.y + (resized.stepU.y + resized.stepV.y) * 0.5f
        val hw = resized.width * 0.5f
        val hh = resized.height * 0.5f
        return copy(
            bounds = RectF(newCenterX - hw, newCenterY - hh, newCenterX + hw, newCenterY + hh),
            customFontSize = null
        )
    }

    fun getEffectiveTextColor(): Int {
        return customTextColor ?: 0xFF000000.toInt()
    }

    fun getEffectiveStrokeColor(textColor: Int = getEffectiveTextColor()): Int {
        return customOutlineColor ?: TextBlock.computeContrastingStrokeColor(textColor)
    }

    fun effectiveOutlineScale(defaultRenderConfig: RenderConfig = RenderConfig()): Float {
        return TextBlock.outlineScaleFromWidthRatio(
            customOutlineWidthRatio ?: defaultRenderConfig.defaultOutlineWidthRatio
        )
    }

    fun effectiveOutlineWidthRatio(defaultRenderConfig: RenderConfig = RenderConfig()): Float? {
        return customOutlineWidthRatio ?: defaultRenderConfig.defaultOutlineWidthRatio
    }

    fun effectiveLineSpacingMultiplier(defaultRenderConfig: RenderConfig = RenderConfig()): Float {
        val raw = customLineSpacingMultiplier ?: defaultRenderConfig.defaultLineSpacingMultiplier
        return raw?.let(TextBlock::clampLineSpacingMultiplier)
            ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
    }

    fun effectiveLetterSpacing(defaultRenderConfig: RenderConfig = RenderConfig()): Float {
        val raw = customLetterSpacing ?: defaultRenderConfig.defaultLetterSpacing
        return raw?.let(TextBlock::clampLetterSpacing)
            ?: TextBlock.DEFAULT_LETTER_SPACING_EM
    }

    fun isHyphenWrapEffective(defaultRenderConfig: RenderConfig = RenderConfig()): Boolean {
        return customHyphenWrap
            ?: defaultRenderConfig.defaultHyphenWrap
            ?: CustomFontFamily.usesCharacterWrapByDefault(
                fontFamily = customFontFamily,
                importedFontId = customImportedFontId
            )
    }

    fun effectiveJitterAmount(): Float {
        return customJitterAmount?.let(TextBlock::clampJitterAmount) ?: TextBlock.DEFAULT_JITTER_AMOUNT
    }

    fun effectiveFlowMode(): TextFlowMode {
        return customFlowMode ?: TextFlowMode.NORMAL
    }

    fun effectiveJitterSeed(): Int {
        return customJitterSeed ?: TextBlock.computeAutoJitterSeed(originalText, translatedText)
    }

    fun rerollJitterSeed(): EditableRenderBlock {
        val current = effectiveJitterSeed()
        return copy(customJitterSeed = TextBlock.nextRandomJitterSeed(current))
    }

    /**
     * Copies selected style properties from [source] without altering text content,
     * manual font size, box bounds, rotation, vertical orientation, or target seed.
     */
    fun applyStyleFrom(
        source: EditableRenderBlock,
        options: StyleApplyOptions
    ): EditableRenderBlock {
        return copy(
            customOutlineWidthRatio = if (options.outlineSize) source.customOutlineWidthRatio else customOutlineWidthRatio,
            isOutlineEnabled = if (options.outlineEnabled) source.isOutlineEnabled else isOutlineEnabled,
            customLineSpacingMultiplier = if (options.lineSpacing) source.customLineSpacingMultiplier else customLineSpacingMultiplier,
            customLetterSpacing = if (options.letterSpacing) source.customLetterSpacing else customLetterSpacing,
            customHyphenWrap = if (options.hyphenWrap) source.customHyphenWrap else customHyphenWrap,
            customFontFamily = if (options.fontAndStyle) source.customFontFamily else customFontFamily,
            customImportedFontId = if (options.fontAndStyle) source.customImportedFontId else customImportedFontId,
            customFontStyle = if (options.fontAndStyle) source.customFontStyle else customFontStyle,
            customAlignment = if (options.alignment) source.customAlignment else customAlignment,
            customTextColor = if (options.colors) source.customTextColor else customTextColor,
            customBgColor = if (options.colors) source.customBgColor else customBgColor,
            customOutlineColor = if (options.colors) source.customOutlineColor else customOutlineColor,
            customJitterAmount = if (options.jitter) source.customJitterAmount else customJitterAmount,
            customFlowMode = if (options.flowMode) source.customFlowMode else customFlowMode
        )
    }

    /**
     * Applies [preset] while always preserving text content, manual font size, bounds,
     * rotation angle, seed, and orientation. Colors are only updated when `preset.includeColors` is true.
     */
    fun applyPreset(preset: TypesetStylePreset): EditableRenderBlock {
        return copy(
            customFontFamily = preset.resolvedFontFamily(),
            customImportedFontId = preset.importedFontId?.takeIf { it.isNotBlank() },
            customFontStyle = preset.resolvedFontStyle(),
            customAlignment = preset.resolvedAlignment() ?: customAlignment,
            isOutlineEnabled = preset.outlineEnabled ?: isOutlineEnabled,
            customOutlineWidthRatio = preset.outlineWidthRatio,
            customLineSpacingMultiplier = preset.lineSpacingMultiplier?.let(TextBlock::clampLineSpacingMultiplier),
            customLetterSpacing = preset.letterSpacing?.let(TextBlock::clampLetterSpacing),
            customHyphenWrap = preset.hyphenWrap,
            customJitterAmount = preset.jitterAmount?.let(TextBlock::clampJitterAmount),
            customFlowMode = preset.resolvedFlowMode(),
            customTextColor = if (preset.includeColors) preset.textColor else customTextColor,
            customBgColor = if (preset.includeColors) preset.bgColor else customBgColor,
            customOutlineColor = if (preset.includeColors) preset.outlineColor else customOutlineColor
        )
    }

    fun toStylePreset(
        id: String,
        name: String,
        includeColors: Boolean
    ): TypesetStylePreset {
        return TypesetStylePreset(
            id = id,
            name = name.trim(),
            fontFamily = customFontFamily.name,
            importedFontId = customImportedFontId?.takeIf { it.isNotBlank() },
            fontStyle = customFontStyle.name,
            alignment = customAlignment.name,
            includeColors = includeColors,
            textColor = if (includeColors) customTextColor else null,
            bgColor = if (includeColors) customBgColor else null,
            outlineEnabled = isOutlineEnabled,
            outlineColor = if (includeColors) customOutlineColor else null,
            outlineWidthRatio = customOutlineWidthRatio,
            lineSpacingMultiplier = customLineSpacingMultiplier,
            letterSpacing = customLetterSpacing,
            hyphenWrap = customHyphenWrap,
            jitterAmount = customJitterAmount,
            flowMode = customFlowMode?.name
        )
    }

    fun isAllUppercase(locale: Locale = Locale.getDefault()): Boolean {
        return translatedText.any { it.isUpperCase() || it.isLowerCase() } &&
            translatedText == translatedText.uppercase(locale)
    }

    fun isAllLowercase(locale: Locale = Locale.getDefault()): Boolean {
        return translatedText.any { it.isUpperCase() || it.isLowerCase() } &&
            translatedText == translatedText.lowercase(locale)
    }

    fun withUppercase(locale: Locale = Locale.getDefault()): EditableRenderBlock {
        return copy(translatedText = translatedText.uppercase(locale))
    }

    fun withLowercase(locale: Locale = Locale.getDefault()): EditableRenderBlock {
        return copy(translatedText = translatedText.lowercase(locale))
    }

    /**
     * Deep-clones this text box with a fresh [newId] for copy-paste, dropping source OCR text and
     * line quads so the copy is fully independent. Places the copy at the visible viewport center
     * when [forceCenterInViewport] is true or when the source lies outside [visibleViewportRect];
     * otherwise cascades with an edge-flip so pastes near the bottom-right never stack invisibly.
     */
    fun duplicateForPaste(
        newId: Int,
        boundW: Float,
        boundH: Float,
        pasteStepIndex: Int = 1,
        visibleViewportRect: RectF? = null,
        forceCenterInViewport: Boolean = false
    ): EditableRenderBlock {
        val safeBoundW = boundW.coerceAtLeast(0f)
        val safeBoundH = boundH.coerceAtLeast(0f)
        val w = bounds.width().coerceAtLeast(20f).coerceAtMost(safeBoundW)
        val h = bounds.height().coerceAtLeast(20f).coerceAtMost(safeBoundH)
        val maxLeft = (safeBoundW - w).coerceAtLeast(0f)
        val maxTop = (safeBoundH - h).coerceAtLeast(0f)

        val step = (kotlin.math.min(safeBoundW, safeBoundH) * 0.03f).coerceIn(24f, 48f)
        val cycleIndex = ((pasteStepIndex.coerceAtLeast(1) - 1) % 6) + 1

        val hasValidViewport = visibleViewportRect != null &&
            visibleViewportRect.width() > 0f &&
            visibleViewportRect.height() > 0f
        val sourceInViewport = hasValidViewport &&
            bounds.centerX() in visibleViewportRect!!.left..visibleViewportRect.right &&
            bounds.centerY() in visibleViewportRect.top..visibleViewportRect.bottom

        val finalLeft: Float
        val finalTop: Float
        if (hasValidViewport && (forceCenterInViewport || !sourceInViewport)) {
            val offsetFromCenter = step * (cycleIndex - 1)
            val anchorCx = visibleViewportRect!!.centerX() + offsetFromCenter
            val anchorCy = visibleViewportRect.centerY() + offsetFromCenter
            finalLeft = (anchorCx - w * 0.5f).coerceIn(0f, maxLeft)
            finalTop = (anchorCy - h * 0.5f).coerceIn(0f, maxTop)
        } else {
            val delta = step * cycleIndex
            val forwardLeft = bounds.left + delta
            val rawLeft = if (forwardLeft > maxLeft || abs(forwardLeft.coerceIn(0f, maxLeft) - bounds.left) < 4f) {
                bounds.left - delta
            } else {
                forwardLeft
            }
            val forwardTop = bounds.top + delta
            val rawTop = if (forwardTop > maxTop || abs(forwardTop.coerceIn(0f, maxTop) - bounds.top) < 4f) {
                bounds.top - delta
            } else {
                forwardTop
            }
            finalLeft = rawLeft.coerceIn(0f, maxLeft)
            finalTop = rawTop.coerceIn(0f, maxTop)
        }

        return copy(
            id = newId,
            originalText = "",
            bounds = RectF(finalLeft, finalTop, finalLeft + w, finalTop + h),
            fgColor = fgColor.copyOf(),
            bgColor = bgColor.copyOf(),
            lines = emptyList()
        )
    }

    fun toTextBlock(): TextBlock {
        val baseCorners = listOf(
            PointF(bounds.left, bounds.top),
            PointF(bounds.right, bounds.top),
            PointF(bounds.right, bounds.bottom),
            PointF(bounds.left, bounds.bottom)
        )
        val quad = if (abs(angle) > 0.01f) {
            val pivot = PointF(bounds.centerX(), bounds.centerY())
            val rotatedCorners = baseCorners.map { Quadrilateral.rotatePoint(it, pivot, angle) }
            Quadrilateral.fromOrientedPoints(rotatedCorners, angle = angle, isVertical = isVertical, text = originalText)
        } else {
            Quadrilateral.fromPoints(baseCorners, text = originalText)
        }
        val finalLines = if (lines.isNotEmpty()) lines else listOf(quad)

        return TextBlock(
            lines = finalLines,
            text = originalText,
            translatedText = translatedText,
            language = language,
            fgColor = fgColor,
            bgColor = bgColor,
            boundingBox = bounds,
            angle = angle,
            isVertical = isVertical,
            customFontSize = customFontSize,
            customAlignment = customAlignment,
            customFontStyle = customFontStyle,
            customFontFamily = customFontFamily,
            customImportedFontId = customImportedFontId,
            customTextColor = customTextColor,
            customBgColor = customBgColor,
            isManualBounds = true,
            customOutlineEnabled = isOutlineEnabled,
            customOutlineColor = customOutlineColor,
            customOutlineWidthRatio = customOutlineWidthRatio,
            customLineSpacingMultiplier = customLineSpacingMultiplier,
            customLetterSpacing = customLetterSpacing,
            customHyphenWrap = customHyphenWrap,
            customJitterAmount = customJitterAmount,
            customJitterSeed = customJitterSeed,
            customFlowMode = customFlowMode,
            bubbleBounds = lines.firstNotNullOfOrNull { it.bubbleBounds }
        )
    }

    companion object {
        /**
         * Returns true when any block was added, removed, reordered, moved, resized, rotated,
         * edited, or restyled relative to [baseline]. Compares scalar fields explicitly so
         * JVM/Android `RectF` and `IntArray` reference equality never causes false positives.
         */
        fun hasVisualChanges(
            current: List<EditableRenderBlock>,
            baseline: List<EditableRenderBlock>
        ): Boolean {
            if (current.size != baseline.size) return true
            for (i in current.indices) {
                val a = current[i]
                val b = baseline[i]
                if (a.id != b.id ||
                    a.originalText != b.originalText ||
                    a.translatedText != b.translatedText ||
                    abs(a.bounds.left - b.bounds.left) > 0.01f ||
                    abs(a.bounds.top - b.bounds.top) > 0.01f ||
                    abs(a.bounds.right - b.bounds.right) > 0.01f ||
                    abs(a.bounds.bottom - b.bounds.bottom) > 0.01f ||
                    a.customFontSize != b.customFontSize ||
                    a.customAlignment != b.customAlignment ||
                    a.customFontStyle != b.customFontStyle ||
                    a.customFontFamily != b.customFontFamily ||
                    a.customImportedFontId != b.customImportedFontId ||
                    a.customTextColor != b.customTextColor ||
                    a.customBgColor != b.customBgColor ||
                    a.isOutlineEnabled != b.isOutlineEnabled ||
                    a.customOutlineColor != b.customOutlineColor ||
                    a.customOutlineWidthRatio != b.customOutlineWidthRatio ||
                    a.customLineSpacingMultiplier != b.customLineSpacingMultiplier ||
                    a.customLetterSpacing != b.customLetterSpacing ||
                    a.customHyphenWrap != b.customHyphenWrap ||
                    a.customJitterAmount != b.customJitterAmount ||
                    a.customJitterSeed != b.customJitterSeed ||
                    a.customFlowMode != b.customFlowMode ||
                    a.isVertical != b.isVertical ||
                    abs(a.angle - b.angle) > 0.01f
                ) {
                    return true
                }
            }
            return false
        }

        fun matchesApplyScope(
            target: EditableRenderBlock,
            source: EditableRenderBlock,
            scope: StyleApplyScope,
            isTargetVertical: Boolean
        ): Boolean {
            if (target.id == source.id) return false
            return when (scope) {
                StyleApplyScope.ALL_OTHER -> true
                StyleApplyScope.SAME_FONT ->
                    target.customFontFamily == source.customFontFamily &&
                        target.customImportedFontId == source.customImportedFontId
                StyleApplyScope.HORIZONTAL_ONLY -> !isTargetVertical
            }
        }

        fun applyStyleToBlocks(
            blocks: List<EditableRenderBlock>,
            source: EditableRenderBlock,
            scope: StyleApplyScope,
            options: StyleApplyOptions,
            isVerticalPredicate: (EditableRenderBlock) -> Boolean
        ): Pair<List<EditableRenderBlock>, Int> {
            if (!options.hasAnySelected()) return blocks to 0
            var changedCount = 0
            val updated = blocks.map { block ->
                if (matchesApplyScope(block, source, scope, isVerticalPredicate(block))) {
                    changedCount++
                    block.applyStyleFrom(source, options)
                } else {
                    block
                }
            }
            return updated to changedCount
        }

        fun fromTextBlock(
            id: Int,
            block: TextBlock,
            defaultDisableFontBorder: Boolean = false
        ): EditableRenderBlock {
            val b = if (block.boundingBox.width() > 0 && block.boundingBox.height() > 0) {
                block.boundingBox
            } else {
                block.mergedBoundingBox()
            }
            val safeBounds = if (b.width() > 0 && b.height() > 0) b else RectF(0f, 0f, 100f, 100f)

            return EditableRenderBlock(
                id = id,
                originalText = block.text,
                translatedText = if (block.translatedText.isNotBlank()) block.translatedText else block.text,
                bounds = RectF(safeBounds.left, safeBounds.top, safeBounds.right, safeBounds.bottom),
                customFontSize = block.customFontSize,
                customAlignment = block.customAlignment ?: TextAlignment.CENTER,
                customFontStyle = block.customFontStyle ?: CustomFontStyle.NORMAL,
                customFontFamily = block.customFontFamily ?: CustomFontFamily.SYSTEM_DEFAULT,
                customImportedFontId = block.customImportedFontId,
                customTextColor = block.customTextColor,
                customBgColor = block.customBgColor,
                isOutlineEnabled = block.isOutlineEffective(defaultDisableFontBorder),
                customOutlineColor = block.customOutlineColor,
                customOutlineWidthRatio = block.customOutlineWidthRatio,
                customLineSpacingMultiplier = block.customLineSpacingMultiplier,
                customLetterSpacing = block.customLetterSpacing,
                customHyphenWrap = block.customHyphenWrap,
                customJitterAmount = block.customJitterAmount,
                customJitterSeed = block.customJitterSeed,
                customFlowMode = block.customFlowMode,
                isVertical = block.isVertical,
                language = block.language,
                fgColor = block.fgColor,
                bgColor = block.bgColor,
                lines = block.lines,
                angle = block.angle
            )
        }

        fun isDarkColor(colorInt: Int): Boolean {
            val r = (colorInt shr 16) and 0xFF
            val g = (colorInt shr 8) and 0xFF
            val b = colorInt and 0xFF
            val lum = (r * 299 + g * 587 + b * 114) / 1000
            return lum < 120
        }

        fun sampleMedianRgb(pixels: IntArray): Int {
            if (pixels.isEmpty()) return Color.WHITE
            val rs = IntArray(pixels.size) { (pixels[it] shr 16) and 0xFF }.apply { sort() }
            val gs = IntArray(pixels.size) { (pixels[it] shr 8) and 0xFF }.apply { sort() }
            val bs = IntArray(pixels.size) { pixels[it] and 0xFF }.apply { sort() }
            val mid = pixels.size / 2
            val r = rs[mid]
            val g = gs[mid]
            val b = bs[mid]
            return when {
                r >= 245 && g >= 245 && b >= 245 -> Color.WHITE
                r <= 18 && g <= 18 && b <= 18 -> Color.BLACK
                else -> (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        fun samplePerimeterBackgroundColor(bitmap: Bitmap, bounds: RectF): Int {
            if (bitmap.width <= 0 || bitmap.height <= 0 || bounds.width() <= 0f || bounds.height() <= 0f) {
                return Color.WHITE
            }
            val insetX = (bounds.width() * 0.08f).coerceAtMost(4f)
            val insetY = (bounds.height() * 0.08f).coerceAtMost(4f)
            val maxX = bitmap.width - 1
            val maxY = bitmap.height - 1
            val l = (bounds.left + insetX).roundToInt().coerceIn(0, maxX)
            val r = (bounds.right - insetX).roundToInt().coerceIn(0, maxX)
            val t = (bounds.top + insetY).roundToInt().coerceIn(0, maxY)
            val b = (bounds.bottom - insetY).roundToInt().coerceIn(0, maxY)
            val x1 = (l + (r - l) / 3f).roundToInt().coerceIn(0, maxX)
            val x2 = (l + (r - l) * 2f / 3f).roundToInt().coerceIn(0, maxX)
            val y1 = (t + (b - t) / 3f).roundToInt().coerceIn(0, maxY)
            val y2 = (t + (b - t) * 2f / 3f).roundToInt().coerceIn(0, maxY)

            val coords = intArrayOf(
                l, t, x1, t, x2, t, r, t,
                r, y1, r, y2,
                r, b, x2, b, x1, b, l, b,
                l, y2, l, y1
            )
            val pixels = IntArray(coords.size / 2) { idx ->
                bitmap.getPixel(coords[idx * 2], coords[idx * 2 + 1])
            }
            return sampleMedianRgb(pixels)
        }

        fun allocateNextBlockId(
            blocks: List<EditableRenderBlock>,
            minNextId: Int
        ): Int {
            val maxExistingId = blocks.maxOfOrNull { it.id } ?: 0
            return maxOf(minNextId, maxExistingId + 1).coerceAtLeast(1)
        }

        fun createManualBlock(
            id: Int,
            bounds: RectF,
            language: Language? = null,
            customBgColor: Int? = null,
            customTextColor: Int? = null,
            isOutlineEnabled: Boolean = true,
            customOutlineColor: Int? = null,
            customFontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
            customImportedFontId: String? = null
        ): EditableRenderBlock {
            val cjkLangs = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)
            val isVert = bounds.height() > bounds.width() * 1.3f && language in cjkLangs
            return EditableRenderBlock(
                id = id,
                originalText = "",
                translatedText = "",
                bounds = RectF(bounds.left, bounds.top, bounds.right, bounds.bottom),
                isVertical = isVert,
                language = language,
                customFontFamily = customFontFamily,
                customImportedFontId = customImportedFontId,
                customTextColor = customTextColor,
                customBgColor = customBgColor,
                isOutlineEnabled = isOutlineEnabled,
                customOutlineColor = customOutlineColor
            )
        }
    }
}
