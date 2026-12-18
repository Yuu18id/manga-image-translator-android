package com.yuu18id.mangatranslator.data.textline

import com.yuu18id.mangatranslator.domain.model.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LanguageDetectorTest {

    private lateinit var detector: LanguageDetector

    @Before
    fun setUp() {
        detector = LanguageDetector()
    }

    @Test
    fun testDetectJapaneseWithKana() {
        assertEquals(Language.JPN, detector.detectScript("こんにちは"))
        assertEquals(Language.JPN, detector.detectScript("魔法少女まどか"))
    }

    @Test
    fun testDetectKorean() {
        assertEquals(Language.KOR, detector.detectScript("안녕하세요"))
    }

    @Test
    fun testDetectChinese() {
        assertEquals(Language.CHS, detector.detectScript("这是中文测试"))
    }

    @Test
    fun testDetectCyrillic() {
        assertEquals(Language.RUS, detector.detectScript("Привет мир"))
    }

    @Test
    fun testDetectArabic() {
        assertEquals(Language.ARA, detector.detectScript("مرحبا بالعالم"))
    }

    @Test
    fun testDetectLatinEnglish() {
        assertEquals(Language.ENG, detector.detectScript("Hello manga world"))
    }

    @Test
    fun testDetectBlankOrSymbolsReturnsNull() {
        assertNull(detector.detectScript(""))
        assertNull(detector.detectScript("   "))
        assertNull(detector.detectScript("12345 !?@"))
    }

    @Test
    fun testIsAlreadyTargetLanguage() {
        assertTrue(detector.isAlreadyTargetLanguage("Hello world", Language.ENG))
        assertFalse(detector.isAlreadyTargetLanguage("Hello world", Language.JPN))
        assertTrue(detector.isAlreadyTargetLanguage("こんにちは", Language.JPN))
    }

    @Test
    fun testDetectUnicodeScriptsKatakanaMixedAndSupplementary() {
        assertEquals(Language.JPN, detector.detectScript("カタカナテスト"))
        assertEquals(Language.JPN, detector.detectScript("東京タワー"))
        assertEquals(Language.JPN, detector.detectScript("한글と日本語の混在"))
        assertEquals(Language.KOR, detector.detectScript("한글漢字テスト".replace("テスト", "")))
        assertNull(detector.detectScript("「……！？」"))
    }

    @Test
    fun testDetectSourceLanguageHandlesCjkeDominanceAndResistsStrayOcrNoise() {
        assertEquals(Language.JPN, detector.detectSourceLanguage(listOf("魔法少女まどか", "大丈夫だ")))
        assertEquals(Language.JPN, detector.detectSourceLanguage(listOf("何だ")))
        assertEquals(Language.KOR, detector.detectSourceLanguage(listOf("안녕하세요", "오늘도 좋은 하루 되세요 노")))
        assertEquals(Language.CHS, detector.detectSourceLanguage(listOf("这是中文漫画的对话内容", "今天天气真好啊ノ")))
        assertEquals(Language.ENG, detector.detectSourceLanguage(listOf("Wait a minute! What are you doing?", "ノ")))
        assertNull(detector.detectSourceLanguage(listOf("……！？", "12345")))
    }
}
