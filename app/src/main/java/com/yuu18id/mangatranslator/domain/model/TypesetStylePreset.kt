package com.yuu18id.mangatranslator.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class TypesetStylePreset(
    val id: String,
    val name: String,
    val fontFamily: String = CustomFontFamily.SYSTEM_DEFAULT.name,
    val importedFontId: String? = null,
    val fontStyle: String = CustomFontStyle.NORMAL.name,
    val alignment: String? = null,
    val includeColors: Boolean = false,
    val textColor: Int? = null,
    val bgColor: Int? = null,
    val outlineEnabled: Boolean? = null,
    val outlineColor: Int? = null,
    val outlineWidthRatio: Float? = null,
    val lineSpacingMultiplier: Float? = null,
    val letterSpacing: Float? = null,
    val hyphenWrap: Boolean? = null
) {
    fun resolvedFontFamily(): CustomFontFamily = CustomFontFamily.fromStoredName(fontFamily)

    fun resolvedFontStyle(): CustomFontStyle =
        runCatching { CustomFontStyle.valueOf(fontStyle) }.getOrDefault(CustomFontStyle.NORMAL)

    fun resolvedAlignment(): TextAlignment? =
        alignment?.let { runCatching { TextAlignment.valueOf(it) }.getOrNull() }

    companion object {
        const val PREF_KEY_PRESETS_JSON = "typeset_style_presets_json"

        fun builtInDefaults(): List<TypesetStylePreset> = listOf(
            TypesetStylePreset(
                id = "builtin_dialogue",
                name = "Dialogue",
                fontFamily = CustomFontFamily.SYSTEM_DEFAULT.name,
                fontStyle = CustomFontStyle.NORMAL.name,
                alignment = TextAlignment.CENTER.name,
                includeColors = false,
                outlineEnabled = true,
                outlineWidthRatio = TextBlock.outlineWidthRatioFromScale(0.85f),
                lineSpacingMultiplier = 1.12f,
                letterSpacing = 0.0f,
                hyphenWrap = false
            ),
            TypesetStylePreset(
                id = "builtin_shout",
                name = "Shout / SFX",
                fontFamily = CustomFontFamily.MANGO.name,
                fontStyle = CustomFontStyle.BOLD.name,
                alignment = TextAlignment.CENTER.name,
                includeColors = false,
                outlineEnabled = true,
                outlineWidthRatio = TextBlock.outlineWidthRatioFromScale(1.65f),
                lineSpacingMultiplier = 1.00f,
                letterSpacing = 0.04f,
                hyphenWrap = true
            ),
            TypesetStylePreset(
                id = "builtin_narration",
                name = "Narration",
                fontFamily = CustomFontFamily.SYSTEM_DEFAULT.name,
                fontStyle = CustomFontStyle.NORMAL.name,
                alignment = TextAlignment.LEFT.name,
                includeColors = true,
                textColor = 0xFF000000.toInt(),
                bgColor = 0xFFFFFFFF.toInt(),
                outlineEnabled = false,
                outlineColor = null,
                outlineWidthRatio = null,
                lineSpacingMultiplier = 1.24f,
                letterSpacing = 0.0f,
                hyphenWrap = false
            ),
            TypesetStylePreset(
                id = "builtin_whisper",
                name = "Whisper",
                fontFamily = CustomFontFamily.SYSTEM_DEFAULT.name,
                fontStyle = CustomFontStyle.ITALIC.name,
                alignment = TextAlignment.CENTER.name,
                includeColors = false,
                outlineEnabled = true,
                outlineWidthRatio = TextBlock.outlineWidthRatioFromScale(0.45f),
                lineSpacingMultiplier = 1.14f,
                letterSpacing = 0.06f,
                hyphenWrap = false
            )
        )
    }
}
