package com.yuu18id.mangatranslator.domain.model

import androidx.compose.runtime.Immutable

@Immutable
data class TranslationConfig(
    val detector: DetectorConfig = DetectorConfig(),
    val ocr: OcrConfig = OcrConfig(),
    val translator: TranslatorConfig = TranslatorConfig(
        translatorType = TranslatorType.NONE,
        targetLang = Language.ENG,
        sourceLang = null
    ),
    val inpainter: InpaintConfig = InpaintConfig(),
    val render: RenderConfig = RenderConfig()
)

@Immutable
data class DetectorConfig(
    val textScoreThreshold: Float = 0.35f,
    val bubbleScoreThreshold: Float = 0.45f
)

@Immutable
data class OcrConfig(
    val ocrType: OcrType = OcrType.HAYAI_OCR,
    val minTextLength: Int = 0
)

@Immutable
data class TranslatorConfig(
    val translatorType: TranslatorType = TranslatorType.NONE,
    val targetLang: Language = Language.ENG,
    val sourceLang: Language? = null,
    val useCustomSystemPrompt: Boolean = false,
    val systemPrompt: String = ""
) {
    val activeCustomPrompt: String?
        get() = if (useCustomSystemPrompt && systemPrompt.isNotBlank()) systemPrompt else null
}

@Immutable
data class InpaintConfig(
    val inpainterType: InpainterType = InpainterType.AOT,
    val inpaintingSize: Int = 512,
    val maskDilationOffset: Int = 20
)

@Immutable
data class RenderConfig(
    val alignment: TextAlignment = TextAlignment.AUTO,
    val direction: TextDirection = TextDirection.AUTO,
    val fontSizeOffset: Int = 0,
    val fontSizeMinimum: Int = -1,
    val disableFontBorder: Boolean = false,
    val defaultFontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
    val defaultImportedFontId: String? = null,
    val defaultOutlineWidthRatio: Float? = null,
    val defaultLineSpacingMultiplier: Float? = null,
    val defaultLetterSpacing: Float? = null,
    val defaultHyphenWrap: Boolean? = null
)
