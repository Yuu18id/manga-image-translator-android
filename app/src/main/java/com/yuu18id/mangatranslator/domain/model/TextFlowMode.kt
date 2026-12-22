package com.yuu18id.mangatranslator.domain.model

enum class TextFlowMode {
    NORMAL,
    ARCH,
    WAVE,
    CASCADE;

    companion object {
        fun fromStoredName(rawName: String?): TextFlowMode {
            if (rawName.isNullOrBlank()) return NORMAL
            return entries.firstOrNull { it.name == rawName } ?: NORMAL
        }
    }
}
