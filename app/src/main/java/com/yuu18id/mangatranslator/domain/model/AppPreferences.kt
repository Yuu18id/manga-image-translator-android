package com.yuu18id.mangatranslator.domain.model

import androidx.compose.runtime.Immutable

enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromStoredName(raw: String?): AppThemeMode {
            if (raw.isNullOrBlank()) return SYSTEM
            return runCatching { valueOf(raw) }.getOrDefault(SYSTEM)
        }
    }
}

enum class ReaderMode {
    AUTO,
    WEBTOON,
    MANGA_RTL,
    COMIC_LTR;

    companion object {
        fun fromStoredName(raw: String?): ReaderMode {
            if (raw.isNullOrBlank()) return AUTO
            return runCatching { valueOf(raw) }.getOrDefault(AUTO)
        }

        /**
         * Resolves [AUTO] to a concrete reading mode using page aspect ratio (for vertical webtoons)
         * and detected source language (for Japanese RTL manga vs LTR comics).
         */
        fun resolveEffectiveMode(
            preferred: ReaderMode,
            sourceLang: Language?,
            pageAspectHeightOverWidth: Float? = null
        ): ReaderMode {
            if (preferred != AUTO) return preferred
            if (pageAspectHeightOverWidth != null && pageAspectHeightOverWidth >= 1.95f) {
                return WEBTOON
            }
            return when (sourceLang) {
                Language.JPN -> MANGA_RTL
                Language.KOR -> WEBTOON
                else -> COMIC_LTR
            }
        }
    }
}

enum class ProviderReadinessState {
    FREE,
    VERIFIED,
    SAVED_UNVERIFIED,
    INVALID,
    NEEDS_KEY,
    CLEAN_ONLY
}

@Immutable
data class ProviderReadinessInfo(
    val type: TranslatorType,
    val state: ProviderReadinessState,
    val activeModel: String? = null
) {
    val isReadyToTranslate: Boolean
        get() = state == ProviderReadinessState.FREE ||
            state == ProviderReadinessState.VERIFIED ||
            state == ProviderReadinessState.SAVED_UNVERIFIED ||
            state == ProviderReadinessState.CLEAN_ONLY
}
