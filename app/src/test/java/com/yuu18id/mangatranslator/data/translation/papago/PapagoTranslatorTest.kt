package com.yuu18id.mangatranslator.data.translation.papago

import com.yuu18id.mangatranslator.domain.model.Language
import org.junit.Assert.assertEquals
import org.junit.Test

class PapagoTranslatorTest {

    @Test
    fun toPapagoLanguageCode_mapsChineseIndonesianAndCoreLanguagesCorrectly() {
        assertEquals("en", PapagoTranslator.toPapagoLanguageCode(Language.ENG))
        assertEquals("ja", PapagoTranslator.toPapagoLanguageCode(Language.JPN))
        assertEquals("ko", PapagoTranslator.toPapagoLanguageCode(Language.KOR))
        assertEquals("zh-CN", PapagoTranslator.toPapagoLanguageCode(Language.CHS))
        assertEquals("zh-TW", PapagoTranslator.toPapagoLanguageCode(Language.CHT))
        assertEquals("id", PapagoTranslator.toPapagoLanguageCode(Language.IND))
        assertEquals("pt", PapagoTranslator.toPapagoLanguageCode(Language.POR))
        assertEquals("vi", PapagoTranslator.toPapagoLanguageCode(Language.VIE))
        assertEquals("th", PapagoTranslator.toPapagoLanguageCode(Language.THA))
        assertEquals("de", PapagoTranslator.toPapagoLanguageCode(Language.DEU))
        assertEquals("es", PapagoTranslator.toPapagoLanguageCode(Language.ESP))
        assertEquals("fr", PapagoTranslator.toPapagoLanguageCode(Language.FRA))
        assertEquals("it", PapagoTranslator.toPapagoLanguageCode(Language.ITA))
        assertEquals("ru", PapagoTranslator.toPapagoLanguageCode(Language.RUS))
        assertEquals("sv", PapagoTranslator.toPapagoLanguageCode(Language.SWE))
        assertEquals("auto", PapagoTranslator.toPapagoLanguageCode(null))
    }
}
