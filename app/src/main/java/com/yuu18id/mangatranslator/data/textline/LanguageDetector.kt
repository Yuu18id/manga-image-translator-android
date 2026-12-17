package com.yuu18id.mangatranslator.data.textline

import com.yuu18id.mangatranslator.domain.model.Language
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LanguageDetector @Inject constructor() {
    fun detectScript(text: String): Language? {
        if (text.isBlank()) return null

        var hasKorean = false
        var hasChinese = false
        var hasCyrillic = false
        var hasArabic = false
        var hasLatin = false

        var i = 0
        val len = text.length
        while (i < len) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA -> return Language.JPN
                Character.UnicodeScript.HANGUL -> hasKorean = true
                Character.UnicodeScript.HAN -> hasChinese = true
                Character.UnicodeScript.CYRILLIC -> hasCyrillic = true
                Character.UnicodeScript.ARABIC -> hasArabic = true
                Character.UnicodeScript.LATIN -> hasLatin = true
                else -> Unit
            }
        }

        return when {
            hasKorean -> Language.KOR
            hasChinese -> Language.CHS
            hasCyrillic -> Language.RUS
            hasArabic -> Language.ARA
            hasLatin -> Language.ENG
            else -> null
        }
    }

    fun isAlreadyTargetLanguage(text: String, targetLanguage: Language): Boolean {
        val detected = detectScript(text)
        return detected == targetLanguage
    }
}
