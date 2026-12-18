package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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

    fun effectiveOutlineScale(): Float {
        return TextBlock.outlineScaleFromWidthRatio(customOutlineWidthRatio)
    }

    fun effectiveLineSpacingMultiplier(): Float {
        return customLineSpacingMultiplier?.let(TextBlock::clampLineSpacingMultiplier)
            ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
    }

    fun effectiveLetterSpacing(): Float {
        return customLetterSpacing?.let(TextBlock::clampLetterSpacing)
            ?: TextBlock.DEFAULT_LETTER_SPACING_EM
    }

    fun isHyphenWrapEffective(): Boolean {
        return customHyphenWrap ?: CustomFontFamily.usesCharacterWrapByDefault(
            fontFamily = customFontFamily,
            importedFontId = customImportedFontId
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
            bubbleBounds = lines.firstNotNullOfOrNull { it.bubbleBounds }
        )
    }

    companion object {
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

        fun createManualBlock(
            id: Int,
            bounds: RectF,
            language: Language? = null,
            customBgColor: Int? = Color.WHITE,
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
