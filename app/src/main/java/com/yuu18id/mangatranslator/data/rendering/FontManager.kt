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

        internal fun assetPathFor(fontFamily: CustomFontFamily): String = when (fontFamily) {
            CustomFontFamily.WILD_WORDS -> "fonts/cc-wild-words-roman.ttf"
            CustomFontFamily.BADABOOM -> "fonts/BADABB__.TTF"
            CustomFontFamily.MANGO -> "fonts/Mango.otf"
        }
    }

    private var customFont: Typeface? = null

    private val assetTypefaces: Map<CustomFontFamily, Lazy<Typeface?>> =
        CustomFontFamily.entries.associateWith { family ->
            lazy { loadAssetTypeface(family) }
        }

    private fun loadAssetTypeface(fontFamily: CustomFontFamily): Typeface? {
        val path = assetPathFor(fontFamily)
        return try {
            Typeface.createFromAsset(context.assets, path).also {
                Log.i(TAG, "Loaded ${fontFamily.displayName} font from assets/$path")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load ${fontFamily.displayName} font from assets/$path: ${e.message}", e)
            null
        }
    }

    fun getTypefaceForFamily(fontFamily: CustomFontFamily): Typeface? {
        return assetTypefaces[fontFamily]?.value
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
            Language.JPN, Language.CHS, Language.CHT, Language.KOR -> {
                Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            else -> {
                getTypefaceForFamily(fontFamily)
                    ?: getTypefaceForFamily(CustomFontFamily.WILD_WORDS)
                    ?: Typeface.DEFAULT_BOLD
            }
        }

        val styleFlag = when (fontStyle) {
            CustomFontStyle.NORMAL -> Typeface.NORMAL
            CustomFontStyle.BOLD -> Typeface.BOLD
            CustomFontStyle.ITALIC -> Typeface.ITALIC
            CustomFontStyle.BOLD_ITALIC -> Typeface.BOLD_ITALIC
        }

        return Typeface.create(baseTypeface, styleFlag)
    }
}
