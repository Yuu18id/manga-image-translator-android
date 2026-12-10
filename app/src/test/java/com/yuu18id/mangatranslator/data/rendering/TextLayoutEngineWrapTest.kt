package com.yuu18id.mangatranslator.data.rendering

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextLayoutEngineWrapTest {

    // Fixed-width monospace width measurer (10px per char) for deterministic JVM tests
    private val fixedWidthMeasurer: (String) -> Float = { s -> s.length * 10f }

    @Test
    fun wrapHorizontalLines_wrapsSpacelessCjkAndLongTokensAtCharBoundaries() {
        val longCjk = "お前はもう死んでいるかもしれない" // 17 chars = 170px
        val lines = TextLayoutEngine.wrapHorizontalLines(
            text = longCjk,
            maxSpan = 60f,
            measureWidth = fixedWidthMeasurer
        )

        assertTrue("Long spaceless CJK string must wrap across multiple lines", lines.size >= 3)
        assertTrue(
            "Every wrapped line must fit maxSpan (<= 60px)",
            lines.all { fixedWidthMeasurer(it) <= 60f }
        )
        assertEquals(longCjk, lines.joinToString(""))
    }

    @Test
    fun wrapHorizontalLines_preservesWordWrappingAndBalancesOrphanWords() {
        val dialogue = "What on earth is going on here"
        val lines = TextLayoutEngine.wrapHorizontalLines(
            text = dialogue,
            maxSpan = 160f,
            measureWidth = fixedWidthMeasurer
        )

        assertTrue(lines.size >= 2)
        assertTrue(lines.all { fixedWidthMeasurer(it) <= 160f })
        assertEquals(dialogue, lines.joinToString(" "))
    }

    @Test
    fun wrapHorizontalLines_keepsNonCjkWordsIntactOnNarrowWidthInsteadOfSplittingLetters() {
        val indonesian = "APA KENAPA BERHENTI SEKARANG"
        val lines = TextLayoutEngine.wrapHorizontalLines(
            text = indonesian,
            maxSpan = 40f, // 40px fits <= 4 chars, smaller than KENAPA(60), BERHENTI(80), SEKARANG(80)
            measureWidth = fixedWidthMeasurer
        )

        assertEquals(listOf("APA", "KENAPA", "BERHENTI", "SEKARANG"), lines)
    }

    @Test
    fun searchOptimalHorizontalLayout_shrinksFontSizeForWholeWordsAndPreservesSingleLinePerWord() {
        // Scaled monospace measurer: 1.0px per char per fontSize point (10 chars @ 10pt = 100px)
        val proportionalMeasurer: (String, Float) -> Float = { s, size -> s.length * size * 0.6f }

        // 1. Tall narrow box (75 x 260): "KENAPA"(6 chars -> 6*24*0.6=86.4px at 24pt) must NOT trigger mid-word split;
        //    font size must downscale so KENAPA fits whole inside <= 75*1.05 = 78.75px.
        val fitted = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "APA KENAPA KAMU DI SINI",
            minSize = 12f,
            maxSize = 32f,
            maxWidth = 75f,
            maxHeight = 260f,
            measureAtFontSize = proportionalMeasurer
        )
        assertEquals(
            listOf("APA", "KENAPA", "KAMU", "DI", "SINI"),
            fitted.lines.flatMap { it.split(" ") }
        )
        assertTrue("Font size must remain well below 24pt so KENAPA fits intact (${fitted.fontSize})", fitted.fontSize <= 22.0f)
        assertTrue("Longest word must fit within allowed box width", fitted.totalWidth <= 75f * 1.05f)

        // 2. Super narrow box (45 x 200) with minSize=12f: secondary downscale pass shrinks below 12f down to ~6f..12f
        val narrowFitted = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "APA MENYEBALKAN", // MENYEBALKAN = 11 chars * 0.6 = 6.6*size -> @12pt=79.2px, @7pt=46.2px <= 47.25px
            minSize = 12f,
            maxSize = 28f,
            hardMinSize = 6f,
            maxWidth = 45f,
            maxHeight = 200f,
            measureAtFontSize = proportionalMeasurer
        )
        assertEquals(listOf("APA", "MENYEBALKAN"), narrowFitted.lines)
        assertTrue("Narrow box should downscale below 12f so word fits (${narrowFitted.fontSize})", narrowFitted.fontSize < 12f)

        // 3. Impossibly tiny box (20 x 200): even at 6f word is wider, MUST still stay whole on 1 line
        val tinyFallback = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "APA MENYEBALKAN",
            minSize = 12f,
            maxSize = 24f,
            hardMinSize = 6f,
            maxWidth = 20f,
            maxHeight = 200f,
            measureAtFontSize = proportionalMeasurer
        )
        assertEquals(listOf("APA", "MENYEBALKAN"), tinyFallback.lines)
        assertEquals(6f, tinyFallback.fontSize, 0.01f)
    }
}
