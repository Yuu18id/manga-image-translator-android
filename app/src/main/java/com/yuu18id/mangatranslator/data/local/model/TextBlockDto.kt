package com.yuu18id.mangatranslator.data.local.model

import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import kotlinx.serialization.Serializable

@Serializable
data class TextBlockDto(
    val text: String,
    val translatedText: String = "",
    val language: String? = null,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val angle: Float = 0f,
    val isVertical: Boolean = false,
    val customFontSize: Float? = null,
    val customAlignment: String? = null,
    val customFontStyle: String? = null,
    val customFontFamily: String? = null,
    val customImportedFontId: String? = null,
    val customTextColor: Int? = null,
    val customBgColor: Int? = null,
    val fgColor: List<Int> = listOf(0, 0, 0),
    val bgColor: List<Int> = listOf(255, 255, 255),
    val isManualBounds: Boolean = false,
    val customOutlineEnabled: Boolean? = null,
    val customOutlineColor: Int? = null,
    val customOutlineWidthRatio: Float? = null,
    val customLineSpacingMultiplier: Float? = null,
    val customLetterSpacing: Float? = null,
    val customHyphenWrap: Boolean? = null,
    val customJitterAmount: Float? = null,
    val customJitterSeed: Int? = null,
    val customFlowMode: String? = null,
    val bubbleLeft: Float? = null,
    val bubbleTop: Float? = null,
    val bubbleRight: Float? = null,
    val bubbleBottom: Float? = null
) {
    fun toDomain(): TextBlock {
        val parsedBubbleBounds = if (
            bubbleLeft != null && bubbleTop != null && bubbleRight != null && bubbleBottom != null &&
            bubbleRight > bubbleLeft && bubbleBottom > bubbleTop
        ) {
            RectF(bubbleLeft, bubbleTop, bubbleRight, bubbleBottom)
        } else {
            null
        }
        return TextBlock(
            lines = emptyList(),
            text = text,
            translatedText = translatedText,
            language = language?.let { runCatching { Language.valueOf(it) }.getOrNull() },
            fgColor = fgColor.toIntArray(),
            bgColor = bgColor.toIntArray(),
            boundingBox = RectF(left, top, right, bottom),
            angle = angle,
            isVertical = isVertical,
            customFontSize = customFontSize,
            customAlignment = customAlignment?.let { runCatching { TextAlignment.valueOf(it) }.getOrNull() },
            customFontStyle = customFontStyle?.let { runCatching { CustomFontStyle.valueOf(it) }.getOrNull() },
            customFontFamily = customFontFamily?.let { CustomFontFamily.fromStoredName(it) },
            customImportedFontId = customImportedFontId?.takeIf { it.isNotBlank() },
            customTextColor = customTextColor,
            customBgColor = customBgColor,
            isManualBounds = isManualBounds,
            customOutlineEnabled = customOutlineEnabled,
            customOutlineColor = customOutlineColor,
            customOutlineWidthRatio = customOutlineWidthRatio,
            customLineSpacingMultiplier = customLineSpacingMultiplier,
            customLetterSpacing = customLetterSpacing,
            customHyphenWrap = customHyphenWrap,
            customJitterAmount = customJitterAmount?.let(TextBlock::clampJitterAmount),
            customJitterSeed = customJitterSeed,
            customFlowMode = customFlowMode?.let(TextFlowMode::fromStoredName),
            bubbleBounds = parsedBubbleBounds
        )
    }

    companion object {
        fun fromDomain(block: TextBlock): TextBlockDto = TextBlockDto(
            text = block.text,
            translatedText = block.translatedText,
            language = block.language?.name,
            left = block.boundingBox.left,
            top = block.boundingBox.top,
            right = block.boundingBox.right,
            bottom = block.boundingBox.bottom,
            angle = block.angle,
            isVertical = block.isVertical,
            customFontSize = block.customFontSize,
            customAlignment = block.customAlignment?.name,
            customFontStyle = block.customFontStyle?.name,
            customFontFamily = block.customFontFamily?.name,
            customImportedFontId = block.customImportedFontId,
            customTextColor = block.customTextColor,
            customBgColor = block.customBgColor,
            fgColor = block.fgColor.toList(),
            bgColor = block.bgColor.toList(),
            isManualBounds = block.isManualBounds,
            customOutlineEnabled = block.customOutlineEnabled,
            customOutlineColor = block.customOutlineColor,
            customOutlineWidthRatio = block.customOutlineWidthRatio,
            customLineSpacingMultiplier = block.customLineSpacingMultiplier,
            customLetterSpacing = block.customLetterSpacing,
            customHyphenWrap = block.customHyphenWrap,
            customJitterAmount = block.customJitterAmount,
            customJitterSeed = block.customJitterSeed,
            customFlowMode = block.customFlowMode?.name,
            bubbleLeft = block.bubbleBounds?.left,
            bubbleTop = block.bubbleBounds?.top,
            bubbleRight = block.bubbleBounds?.right,
            bubbleBottom = block.bubbleBounds?.bottom
        )
    }
}
