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

    /**
     * Detects the dominant source language across one or more OCR text blocks on a page.
     * Aggregates Unicode script counts so stray OCR artifacts (e.g. a single misread katakana
     * stroke inside a Chinese, Korean, or English page) do not override the actual language.
     */
    fun detectSourceLanguage(texts: Iterable<String>): Language? {
        var hiraganaCount = 0
        var katakanaCount = 0
        var hangulCount = 0
        var hanCount = 0
        var latinCount = 0
        var cyrillicCount = 0
        var arabicCount = 0
        var thaiCount = 0
        var greekCount = 0

        for (text in texts) {
            if (text.isBlank()) continue
            var i = 0
            val len = text.length
            while (i < len) {
                val cp = text.codePointAt(i)
                i += Character.charCount(cp)
                when (Character.UnicodeScript.of(cp)) {
                    Character.UnicodeScript.HIRAGANA -> hiraganaCount++
                    Character.UnicodeScript.KATAKANA -> katakanaCount++
                    Character.UnicodeScript.HANGUL -> hangulCount++
                    Character.UnicodeScript.HAN -> hanCount++
                    Character.UnicodeScript.LATIN -> latinCount++
                    Character.UnicodeScript.CYRILLIC -> cyrillicCount++
                    Character.UnicodeScript.ARABIC -> arabicCount++
                    Character.UnicodeScript.THAI -> thaiCount++
                    Character.UnicodeScript.GREEK -> greekCount++
                    else -> Unit
                }
            }
        }

        val kanaCount = hiraganaCount + katakanaCount
        val isJapaneseSignal = kanaCount > 0 && (
            hanCount == 0 ||
                kanaCount >= 4 ||
                (kanaCount >= 2 && kanaCount * 10 >= hanCount) ||
                (hanCount <= 3 && kanaCount >= 1)
            )

        val candidates = listOf(
            Language.JPN to (if (isJapaneseSignal) kanaCount + hanCount else 0),
            Language.KOR to hangulCount,
            Language.CHS to (if (!isJapaneseSignal) hanCount else 0),
            Language.RUS to cyrillicCount,
            Language.ARA to arabicCount,
            Language.THA to thaiCount,
            Language.ELL to greekCount,
            Language.ENG to latinCount
        )

        var bestLang: Language? = null
        var bestScore = 0
        for ((lang, score) in candidates) {
            if (score > bestScore) {
                bestScore = score
                bestLang = lang
            }
        }
        return bestLang
    }

    fun detectSourceLanguage(text: String): Language? = detectSourceLanguage(listOf(text))

    fun isAlreadyTargetLanguage(text: String, targetLanguage: Language): Boolean {
        val detected = detectScript(text)
        return detected == targetLanguage
    }
}
