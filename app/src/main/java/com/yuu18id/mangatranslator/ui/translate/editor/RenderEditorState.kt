package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import kotlin.math.abs

data class EditableRenderBlock(
    val id: Int,
    val originalText: String,
    val translatedText: String,
    val bounds: RectF,
    val customFontSize: Float? = null,
    val customAlignment: TextAlignment = TextAlignment.CENTER,
    val customFontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
    val customFontFamily: CustomFontFamily = CustomFontFamily.WILD_WORDS,
    val customTextColor: Int? = null,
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
        return TextBlock.computeContrastingStrokeColor(textColor)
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
            customTextColor = customTextColor,
            isManualBounds = true
        )
    }

    companion object {
        fun fromTextBlock(id: Int, block: TextBlock): EditableRenderBlock {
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
                customFontFamily = block.customFontFamily ?: CustomFontFamily.WILD_WORDS,
                customTextColor = block.customTextColor,
                isVertical = block.isVertical,
                language = block.language,
                fgColor = block.fgColor,
                bgColor = block.bgColor,
                lines = block.lines,
                angle = block.angle
            )
        }
    }
}
