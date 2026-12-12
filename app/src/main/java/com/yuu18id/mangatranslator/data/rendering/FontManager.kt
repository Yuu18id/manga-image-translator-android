package com.yuu18id.mangatranslator.data.rendering

import android.content.Context
import android.graphics.Typeface
import android.util.Log
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FontManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "FontManager"
        internal const val MANGO_FALLBACK_ASSET_PATH = "fonts/YourHighschoolCrush-Regular.otf"
        private val CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)

        internal fun assetPathFor(fontFamily: CustomFontFamily): String = when (fontFamily) {
            CustomFontFamily.WILD_WORDS -> "fonts/cc-wild-words-roman.ttf"
            CustomFontFamily.BADABOOM -> "fonts/BADABB__.TTF"
            CustomFontFamily.MANGO -> "fonts/Mango.otf"
        }
    }

    private var customFont: Typeface? = null

    private val assetTypefaces: Map<CustomFontFamily, Lazy<Typeface?>> =
        CustomFontFamily.entries.associateWith { family ->
            lazy { loadAssetTypeface(family.displayName, assetPathFor(family)) }
        }

    private val mangoFallbackBaseTypeface: Typeface? by lazy {
        loadAssetTypeface("YourHighschoolCrush", MANGO_FALLBACK_ASSET_PATH)
    }

    private val styledMangoFallbackTypefaces = mutableMapOf<Int, Typeface>()

    private val assetCoverages = mutableMapOf<String, FontGlyphCoverage>()

    private fun loadAssetTypeface(displayName: String, path: String): Typeface? {
        return try {
            Typeface.createFromAsset(context.assets, path).also {
                Log.i(TAG, "Loaded $displayName font from assets/$path")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load $displayName font from assets/$path: ${e.message}", e)
            null
        }
    }

    private fun getCoverageForAsset(path: String): FontGlyphCoverage {
        synchronized(assetCoverages) {
            assetCoverages[path]?.let { return it }
            val loaded = try {
                context.assets.open(path).use { OpenTypeCmapReader.readCoverage(it) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read glyph coverage for assets/$path: ${e.message}", e)
                FontGlyphCoverage.EMPTY
            }
            assetCoverages[path] = loaded
            return loaded
        }
    }

    fun getTypefaceForFamily(fontFamily: CustomFontFamily): Typeface? {
        return assetTypefaces[fontFamily]?.value
    }

    fun getFallbackSpec(
        language: Language,
        fontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
        fontFamily: CustomFontFamily = CustomFontFamily.WILD_WORDS
    ): TextFontFallback? {
        if (customFont != null) return null
        if (language in CJK_LANGUAGES) return null
        if (fontFamily != CustomFontFamily.MANGO) return null

        val fallbackBase = mangoFallbackBaseTypeface ?: return null
        val styleFlag = toTypefaceStyleFlag(fontStyle)
        val styledFallback = synchronized(styledMangoFallbackTypefaces) {
            styledMangoFallbackTypefaces.getOrPut(styleFlag) {
                Typeface.create(fallbackBase, styleFlag)
            }
        }
        return TextFontFallback(
            primaryCoverage = getCoverageForAsset(assetPathFor(CustomFontFamily.MANGO)),
            fallbackTypeface = styledFallback,
            fallbackCoverage = getCoverageForAsset(MANGO_FALLBACK_ASSET_PATH)
        )
    }

    fun setCustomFont(file: File) {
        if (file.exists()) {
            customFont = Typeface.createFromFile(file)
        }
    }

    fun clearCustomFont() {
        customFont = null
    }

    fun getTypefaceForLanguage(
        language: Language,
        fontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
        fontFamily: CustomFontFamily = CustomFontFamily.WILD_WORDS
    ): Typeface {
        val baseTypeface = customFont ?: when (language) {
            in CJK_LANGUAGES -> {
                Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            else -> {
                getTypefaceForFamily(fontFamily)
                    ?: getTypefaceForFamily(CustomFontFamily.WILD_WORDS)
                    ?: Typeface.DEFAULT_BOLD
            }
        }

        return Typeface.create(baseTypeface, toTypefaceStyleFlag(fontStyle))
    }

    private fun toTypefaceStyleFlag(fontStyle: CustomFontStyle): Int = when (fontStyle) {
        CustomFontStyle.NORMAL -> Typeface.NORMAL
        CustomFontStyle.BOLD -> Typeface.BOLD
        CustomFontStyle.ITALIC -> Typeface.ITALIC
        CustomFontStyle.BOLD_ITALIC -> Typeface.BOLD_ITALIC
    }
}
