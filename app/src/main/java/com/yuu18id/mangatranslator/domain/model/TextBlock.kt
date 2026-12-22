package com.yuu18id.mangatranslator.domain.model

import android.graphics.RectF
import androidx.compose.runtime.Immutable
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

@Immutable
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
    val customOutlineWidthRatio: Float? = null,
    val customLineSpacingMultiplier: Float? = null,
    val customLetterSpacing: Float? = null,
    val customHyphenWrap: Boolean? = null,
    val customJitterAmount: Float? = null,
    val customJitterSeed: Int? = null,
    val customFlowMode: TextFlowMode? = null,
    val bubbleBounds: RectF? = null
) {
    fun mergedBoundingBox(): RectF {
        if (isManualBounds || lines.isEmpty()) return boundingBox
        
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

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
        const val DEFAULT_OUTLINE_WIDTH_RATIO = 0.28f
        const val MIN_OUTLINE_SCALE = 0.25f
        const val MAX_OUTLINE_SCALE = 2.50f
        const val DEFAULT_LINE_SPACING_MULTIPLIER = 1.18f
        const val MIN_LINE_SPACING_MULTIPLIER = 0.70f
        const val MAX_LINE_SPACING_MULTIPLIER = 2.00f
        const val DEFAULT_LETTER_SPACING_EM = 0.0f
        const val MIN_LETTER_SPACING_EM = -0.14f
        const val MAX_LETTER_SPACING_EM = 0.35f
        const val DEFAULT_JITTER_AMOUNT = 0.0f
        const val MIN_JITTER_AMOUNT = 0.0f
        const val MAX_JITTER_AMOUNT = 1.0f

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

        fun clampOutlineScale(scale: Float): Float =
            scale.coerceIn(MIN_OUTLINE_SCALE, MAX_OUTLINE_SCALE)

        fun outlineWidthRatioFromScale(scale: Float): Float =
            DEFAULT_OUTLINE_WIDTH_RATIO * clampOutlineScale(scale)

        fun outlineScaleFromWidthRatio(widthRatio: Float?): Float {
            if (widthRatio == null) return 1.0f
            return clampOutlineScale(widthRatio / DEFAULT_OUTLINE_WIDTH_RATIO)
        }

        fun computeEffectiveStrokeWidth(fontSize: Float, outlineWidthRatio: Float?): Float {
            if (outlineWidthRatio == null) {
                return max(5.0f, fontSize * DEFAULT_OUTLINE_WIDTH_RATIO)
            }
            val clampedRatio = outlineWidthRatio.coerceIn(
                DEFAULT_OUTLINE_WIDTH_RATIO * MIN_OUTLINE_SCALE,
                DEFAULT_OUTLINE_WIDTH_RATIO * MAX_OUTLINE_SCALE
            )
            return max(1.5f, fontSize * clampedRatio)
        }

        fun clampLineSpacingMultiplier(multiplier: Float): Float =
            multiplier.coerceIn(MIN_LINE_SPACING_MULTIPLIER, MAX_LINE_SPACING_MULTIPLIER)

        fun clampLetterSpacing(letterSpacing: Float): Float =
            letterSpacing.coerceIn(MIN_LETTER_SPACING_EM, MAX_LETTER_SPACING_EM)

        fun clampJitterAmount(amount: Float): Float =
            amount.coerceIn(MIN_JITTER_AMOUNT, MAX_JITTER_AMOUNT)

        /**
         * Derives a deterministic per-block seed from block text content so moving, resizing,
         * or reopening the editor keeps glyph jitter stable without re-scrambling.
         */
        fun computeAutoJitterSeed(originalText: String, translatedText: String): Int {
            var h = 0x811C9DC5.toInt()
            for (ch in originalText) {
                h = (h xor ch.code) * 0x01000193
            }
            h = (h xor 0xFF) * 0x01000193
            for (ch in translatedText) {
                h = (h xor ch.code) * 0x01000193
            }
            return h xor (h ushr 16)
        }

        fun nextRandomJitterSeed(currentSeed: Int): Int {
            var candidate = Random.nextInt()
            if (candidate == currentSeed || candidate == 0) {
                candidate = (currentSeed xor 0x9E3779B9.toInt()) + 1
            }
            return candidate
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

    fun getEffectiveOutlineWidth(
        fontSize: Float,
        defaultOutlineWidthRatio: Float? = null
    ): Float {
        return computeEffectiveStrokeWidth(fontSize, customOutlineWidthRatio ?: defaultOutlineWidthRatio)
    }

    fun getEffectiveLineSpacingMultiplier(defaultMultiplier: Float? = null): Float {
        val raw = customLineSpacingMultiplier ?: defaultMultiplier
        return raw?.let(::clampLineSpacingMultiplier) ?: DEFAULT_LINE_SPACING_MULTIPLIER
    }

    fun getEffectiveLetterSpacing(defaultLetterSpacing: Float? = null): Float {
        val raw = customLetterSpacing ?: defaultLetterSpacing
        return raw?.let(::clampLetterSpacing) ?: DEFAULT_LETTER_SPACING_EM
    }

    fun isHyphenWrapEffective(
        defaultFontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
        defaultImportedFontId: String? = null,
        defaultHyphenWrap: Boolean? = null
    ): Boolean {
        if (customHyphenWrap != null) return customHyphenWrap
        if (defaultHyphenWrap != null) return defaultHyphenWrap
        val effectiveFamily = customFontFamily ?: defaultFontFamily
        val effectiveImported = customImportedFontId ?: if (customFontFamily == null) defaultImportedFontId else null
        return CustomFontFamily.usesCharacterWrapByDefault(effectiveFamily, effectiveImported)
    }

    fun getEffectiveJitterAmount(defaultJitterAmount: Float? = null): Float {
        val raw = customJitterAmount ?: defaultJitterAmount
        return raw?.let(::clampJitterAmount) ?: DEFAULT_JITTER_AMOUNT
    }

    fun getEffectiveFlowMode(defaultFlowMode: TextFlowMode? = null): TextFlowMode {
        return customFlowMode ?: defaultFlowMode ?: TextFlowMode.NORMAL
    }

    fun resolveJitterSeed(): Int {
        return customJitterSeed ?: computeAutoJitterSeed(text, translatedText)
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
        if (customOutlineWidthRatio != other.customOutlineWidthRatio) return false
        if (customLineSpacingMultiplier != other.customLineSpacingMultiplier) return false
        if (customLetterSpacing != other.customLetterSpacing) return false
        if (customHyphenWrap != other.customHyphenWrap) return false
        if (customJitterAmount != other.customJitterAmount) return false
        if (customJitterSeed != other.customJitterSeed) return false
        if (customFlowMode != other.customFlowMode) return false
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
        result = 31 * result + (customOutlineWidthRatio?.hashCode() ?: 0)
        result = 31 * result + (customLineSpacingMultiplier?.hashCode() ?: 0)
        result = 31 * result + (customLetterSpacing?.hashCode() ?: 0)
        result = 31 * result + (customHyphenWrap?.hashCode() ?: 0)
        result = 31 * result + (customJitterAmount?.hashCode() ?: 0)
        result = 31 * result + (customJitterSeed?.hashCode() ?: 0)
        result = 31 * result + (customFlowMode?.hashCode() ?: 0)
        result = 31 * result + rectHashCode(bubbleBounds)
        return result
    }
}
