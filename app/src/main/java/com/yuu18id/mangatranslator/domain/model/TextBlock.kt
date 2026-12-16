package com.yuu18id.mangatranslator.domain.model

import android.graphics.Color
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

data class TextBlock(
    val lines: List<Quadrilateral>,
    val text: String,
    val translatedText: String = "",
    val language: Language? = null,
    val fgColor: IntArray = intArrayOf(0, 0, 0),
    val bgColor: IntArray = intArrayOf(255, 255, 255),
    val boundingBox: RectF,
    val angle: Float = 0f,
    val isVertical: Boolean = false,
    val isBulletedList: Boolean = false,
    val customFontSize: Float? = null,
    val customAlignment: TextAlignment? = null,
    val customFontStyle: CustomFontStyle? = null,
    val customFontFamily: CustomFontFamily? = null,
    val customImportedFontId: String? = null,
    val customTextColor: Int? = null,
    val customBgColor: Int? = null,
    val isManualBounds: Boolean = false,
    val customOutlineEnabled: Boolean? = null,
    val customOutlineColor: Int? = null,
    val bubbleBounds: RectF? = null
) {
    fun mergedBoundingBox(): RectF {
        if (isManualBounds || lines.isEmpty()) return boundingBox
        
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = Float.MIN_VALUE
        var maxY = Float.MIN_VALUE

        for (line in lines) {
            val rect = line.boundingRect()
            minX = min(minX, rect.left)
            minY = min(minY, rect.top)
            maxX = max(maxX, rect.right)
            maxY = max(maxY, rect.bottom)
        }

        return RectF(minX, minY, maxX, maxY)
    }

    companion object {
        private const val DEFAULT_DARK_COLOR = 0xFF000000.toInt()
        private const val DEFAULT_LIGHT_COLOR = 0xFFFFFFFF.toInt()

        /**
         * Selects a contrasting outline color based on perceived luminance of [textColor]
         * so white/bright dialogue text remains readable with a dark outline.
         */
        fun computeContrastingStrokeColor(textColor: Int): Int {
            val r = (textColor shr 16) and 0xFF
            val g = (textColor shr 8) and 0xFF
            val b = textColor and 0xFF
            val luminance = (r * 299 + g * 587 + b * 114) / 1000
            return if (luminance >= 160) DEFAULT_DARK_COLOR else DEFAULT_LIGHT_COLOR
        }
    }

    fun getEffectiveTextColor(): Int {
        return customTextColor ?: DEFAULT_DARK_COLOR
    }

    fun getEffectiveStrokeColor(textColor: Int = getEffectiveTextColor()): Int {
        return customOutlineColor ?: computeContrastingStrokeColor(textColor)
    }

    fun isOutlineEffective(disableFontBorder: Boolean = false): Boolean {
        return customOutlineEnabled ?: !disableFontBorder
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as TextBlock

        if (lines != other.lines) return false
        if (text != other.text) return false
        if (translatedText != other.translatedText) return false
        if (language != other.language) return false
        if (!fgColor.contentEquals(other.fgColor)) return false
        if (!bgColor.contentEquals(other.bgColor)) return false
        if (boundingBox != other.boundingBox) return false
        if (angle != other.angle) return false
        if (isVertical != other.isVertical) return false
        if (isBulletedList != other.isBulletedList) return false
        if (customFontSize != other.customFontSize) return false
        if (customAlignment != other.customAlignment) return false
        if (customFontStyle != other.customFontStyle) return false
        if (customFontFamily != other.customFontFamily) return false
        if (customImportedFontId != other.customImportedFontId) return false
        if (customTextColor != other.customTextColor) return false
        if (customBgColor != other.customBgColor) return false
        if (isManualBounds != other.isManualBounds) return false
        if (customOutlineEnabled != other.customOutlineEnabled) return false
        if (customOutlineColor != other.customOutlineColor) return false
        if (!rectEquals(bubbleBounds, other.bubbleBounds)) return false

        return true
    }

    private fun rectEquals(a: RectF?, b: RectF?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        return a.left == b.left && a.top == b.top && a.right == b.right && a.bottom == b.bottom
    }

    private fun rectHashCode(r: RectF?): Int {
        if (r == null) return 0
        var h = r.left.hashCode()
        h = 31 * h + r.top.hashCode()
        h = 31 * h + r.right.hashCode()
        h = 31 * h + r.bottom.hashCode()
        return h
    }

    override fun hashCode(): Int {
        var result = lines.hashCode()
        result = 31 * result + text.hashCode()
        result = 31 * result + translatedText.hashCode()
        result = 31 * result + (language?.hashCode() ?: 0)
        result = 31 * result + fgColor.contentHashCode()
        result = 31 * result + bgColor.contentHashCode()
        result = 31 * result + boundingBox.hashCode()
        result = 31 * result + angle.hashCode()
        result = 31 * result + isVertical.hashCode()
        result = 31 * result + isBulletedList.hashCode()
        result = 31 * result + (customFontSize?.hashCode() ?: 0)
        result = 31 * result + (customAlignment?.hashCode() ?: 0)
        result = 31 * result + (customFontStyle?.hashCode() ?: 0)
        result = 31 * result + (customFontFamily?.hashCode() ?: 0)
        result = 31 * result + (customImportedFontId?.hashCode() ?: 0)
        result = 31 * result + (customTextColor?.hashCode() ?: 0)
        result = 31 * result + (customBgColor?.hashCode() ?: 0)
        result = 31 * result + isManualBounds.hashCode()
        result = 31 * result + (customOutlineEnabled?.hashCode() ?: 0)
        result = 31 * result + (customOutlineColor?.hashCode() ?: 0)
        result = 31 * result + rectHashCode(bubbleBounds)
        return result
    }
}
