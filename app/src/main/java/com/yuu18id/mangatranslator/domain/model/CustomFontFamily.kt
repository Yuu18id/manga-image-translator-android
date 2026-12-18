package com.yuu18id.mangatranslator.domain.model

enum class CustomFontFamily(val displayName: String) {
    SYSTEM_DEFAULT("Default"),
    MANGO("Mango");

    companion object {
        fun fromStoredName(rawName: String?): CustomFontFamily {
            if (rawName.isNullOrBlank()) return SYSTEM_DEFAULT
            return entries.firstOrNull { it.name == rawName } ?: SYSTEM_DEFAULT
        }

        fun usesCharacterWrapByDefault(
            fontFamily: CustomFontFamily,
            importedFontId: String? = null
        ): Boolean = importedFontId.isNullOrBlank() && fontFamily == MANGO
    }
}

data class ImportedFontInfo(
    val id: String,
    val displayName: String,
    val filePath: String
)
