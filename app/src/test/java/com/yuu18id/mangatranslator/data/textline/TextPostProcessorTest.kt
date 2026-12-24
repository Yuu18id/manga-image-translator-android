package com.yuu18id.mangatranslator.data.textline

import org.junit.Assert.assertEquals
import org.junit.Test

class TextPostProcessorTest {

    @Test
    fun testWhiteHeartSuitNormalization() {
        val input = "Suki dayo... ♡"
        val expected = "Suki dayo... ♥"
        val actual = TextPostProcessor.processText(input)
        assertEquals(expected, actual)
    }

    @Test
    fun testMultipleHeartVariationsNormalization() {
        val input = "Aku cinta kamu ♡ ❤ 💖 💕 ❥ ❣ !"
        val expected = "Aku cinta kamu ♥ ♥ ♥ ♥ ♥ ♥ !"
        val actual = TextPostProcessor.processText(input)
        assertEquals(expected, actual)
    }

    @Test
    fun testHeartWithVariationSelectors() {
        val input = "Love you \u2764\uFE0F \u2661\uFE0F \u2665\uFE0E"
        val expected = "Love you ♥ ♥ ♥"
        val actual = TextPostProcessor.processText(input)
        assertEquals(expected, actual)
    }

    @Test
    fun testIsDotsOnlyOrEmptyReturnsTrueForDotsAndEmpty() {
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty(""))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("   "))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("....."))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("……"))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("… …"))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("・・・"))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("..."))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("。。。"))
        org.junit.Assert.assertTrue(TextPostProcessor.isDotsOnlyOrEmpty("... , ..."))
    }

    @Test
    fun testIsDotsOnlyOrEmptyReturnsFalseForRealTextOrSymbols() {
        org.junit.Assert.assertFalse(TextPostProcessor.isDotsOnlyOrEmpty("!!!"))
        org.junit.Assert.assertFalse(TextPostProcessor.isDotsOnlyOrEmpty("???"))
        org.junit.Assert.assertFalse(TextPostProcessor.isDotsOnlyOrEmpty("!?!"))
        org.junit.Assert.assertFalse(TextPostProcessor.isDotsOnlyOrEmpty("♥"))
        org.junit.Assert.assertFalse(TextPostProcessor.isDotsOnlyOrEmpty("Wait..."))
        org.junit.Assert.assertFalse(TextPostProcessor.isDotsOnlyOrEmpty("123"))
    }

    @Test
    fun testProcessTextFastPathAndWhitespaceNormalization() {
        assertEquals("", TextPostProcessor.processText(""))
        assertEquals("   ", TextPostProcessor.processText("   "))
        assertEquals("Hello world!", TextPostProcessor.processText("Hello world!"))
        assertEquals("Hello ♥ world", TextPostProcessor.processText("Hello ♥ world"))
        assertEquals("Line1\nLine2", TextPostProcessor.processText("Line1\nLine2"))
        assertEquals("Hello world!", TextPostProcessor.processText("  Hello\t\t world!  "))
        assertEquals("Love ♥!", TextPostProcessor.processText("Love \u200B\u2665\uFE0F!"))
    }

    @Test
    fun testPreservesZwjCompositeEmojisAndZwnjShaping() {
        val family = "Family \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67!"
        val rainbowFlag = "Flag \uD83C\uDFF3\uFE0F\u200D\uD83C\uDF08!"
        val persianZwnj = "\u0645\u06CC\u200C\u0631\u0648\u0645"
        assertEquals(family, TextPostProcessor.processText(family))
        assertEquals(rainbowFlag, TextPostProcessor.processText(rainbowFlag))
        assertEquals(persianZwnj, TextPostProcessor.processText(persianZwnj))
    }
}