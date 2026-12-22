package com.yuu18id.mangatranslator.data.rendering

import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    @Test
    fun isCharacterWrapFont_onlyEnablesMango() {
        assertTrue(TextLayoutEngine.isCharacterWrapFont(CustomFontFamily.MANGO))
        assertFalse(TextLayoutEngine.isCharacterWrapFont(CustomFontFamily.SYSTEM_DEFAULT))
        assertFalse(TextLayoutEngine.isCharacterWrapFont(CustomFontFamily.MANGO, importedFontId = "imported_comic.ttf"))
    }

    @Test
    fun wrapCharacterLines_hyphenatesMidWordBreaksPreservingWidthAndCleanSpaces() {
        val codePointMeasurer: (String) -> Float = { s -> s.codePointCount(0, s.length) * 10f }

        // "OH MY G-" is 80px (> 70px), so stepping back lands on the space before "GOD",
        // leaving "GOD" intact without forcing a hyphen.
        assertEquals(
            listOf("OH MY", "GOD"),
            TextLayoutEngine.wrapCharacterLines("OH MY GOD", 70f, codePointMeasurer)
        )

        // When the hyphenated prefix DOES fit maxSpan (80px), mid-word break inserts "-"
        assertEquals(
            listOf("OH MY G-", "OD"),
            TextLayoutEngine.wrapCharacterLines("OH MY GOD", 80f, codePointMeasurer)
        )

        // Drops trailing/leading spaces cleanly when break lands on or adjacent to space (no hyphen)
        assertEquals(
            listOf("OH MY", "GOD"),
            TextLayoutEngine.wrapCharacterLines("OH MY GOD", 60f, codePointMeasurer)
        )
        assertEquals(
            listOf("OH MY", "GOD"),
            TextLayoutEngine.wrapCharacterLines("OH MY GOD", 50f, codePointMeasurer)
        )

        // Breaks single long SFX word with trailing "-" while fitting <= 30px per line
        assertEquals(
            listOf("BA-", "AA-", "MMM"),
            TextLayoutEngine.wrapCharacterLines("BAAAMMM", 30f, codePointMeasurer)
        )

        // Handles proportional character widths where "-" is narrower than wide letters:
        // "MENGHAN-" = 76px (> 70px), so it backs up to "MENGHA-" (66px <= 70px) leaving "NCURKAN" (70px)
        val proportionalWidth: (String) -> Float = { s ->
            s.sumOf { ch -> if (ch == '-') 6.0 else 10.0 }.toFloat()
        }
        val proportionalWrapped = TextLayoutEngine.wrapCharacterLines("MENGHANCURKAN", 70f, proportionalWidth)
        assertEquals(listOf("MENGHA-", "NCURKAN"), proportionalWrapped)
        assertTrue(proportionalWrapped.all { proportionalWidth(it) <= 70f })

        val proportionalTight = TextLayoutEngine.wrapCharacterLines("MENGHANCURKAN", 60f, proportionalWidth)
        assertEquals(listOf("MENGH-", "ANCUR-", "KAN"), proportionalTight)
        assertTrue(proportionalTight.all { proportionalWidth(it) <= 60f })

        // Respects explicit manual line breaks (no hyphen) and preserves emoji code points
        assertEquals(
            listOf("GO😂", "NOW"),
            TextLayoutEngine.wrapCharacterLines("GO😂\nNOW", 30f, codePointMeasurer)
        )
    }

    @Test
    fun wrapCharacterLines_avoidsPunctuationOrphansDoubleHyphensAndCjkHyphens() {
        val codePointMeasurer: (String) -> Float = { s -> s.codePointCount(0, s.length) * 10f }

        // Never strands trailing punctuation as "BERHENTI-" / "!" -> pulls word char down cleanly
        assertEquals(
            listOf("BERHENT-", "I!"),
            TextLayoutEngine.wrapCharacterLines("BERHENTI!", 80f, codePointMeasurer)
        )
        assertEquals(
            listOf("WHO-", "A!!!"),
            TextLayoutEngine.wrapCharacterLines("WHOA!!!", 50f, codePointMeasurer)
        )

        // Never adds a second hyphen after an existing dash ("TERUS--")
        assertEquals(
            listOf("TERUS-", "MENER-", "US"),
            TextLayoutEngine.wrapCharacterLines("TERUS-MENERUS", 60f, codePointMeasurer)
        )
        // And pulls a letter down instead of starting the next line with "-MENERUS"
        assertEquals(
            listOf("TERU-", "S-ME-", "NERUS"),
            TextLayoutEngine.wrapCharacterLines("TERUS-MENERUS", 50f, codePointMeasurer)
        )

        // CJK characters wrap without inserting ASCII hyphens
        assertEquals(
            listOf("すごい長", "い言葉"),
            TextLayoutEngine.wrapCharacterLines("すごい長い言葉", 40f, codePointMeasurer)
        )

        // Box narrower than char + "-" or punctuation-only cut degrades cleanly without "-" or loops
        assertEquals(
            listOf("B", "A", "M"),
            TextLayoutEngine.wrapCharacterLines("BAM", 10f, codePointMeasurer)
        )
        assertEquals(
            listOf("A", "!"),
            TextLayoutEngine.wrapCharacterLines("A!", 10f, codePointMeasurer)
        )
    }

    @Test
    fun searchOptimalHorizontalLayout_withCharacterWrapping_wrapsDownIntoNarrowBox() {
        val proportionalMeasurer: (String, Float) -> Float = { s, size -> s.length * size * 0.6f }

        // 1. Wide box: scales up as 1 line filling box bounds
        val wideBoxFit = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "BAAAMMM", // 7 chars
            minSize = 12f,
            maxSize = TextLayoutEngine.computeMaxAllowedHorizontalFontSize(
                cleanText = "BAAAMMM",
                maxAvailableHeight = 118f,
                estimatedOriginalFontSize = 20f,
                useCharacterWrapping = true
            ),
            maxWidth = 420f,
            maxHeight = 118f,
            useCharacterWrapping = true,
            measureAtFontSize = proportionalMeasurer
        )
        assertEquals(listOf("BAAAMMM"), wideBoxFit.lines)
        assertTrue("Wide box Mango layout should scale past 50pt (${wideBoxFit.fontSize})", wideBoxFit.fontSize > 50f)
        assertTrue(wideBoxFit.totalWidth <= 420f * 1.05f)
        assertTrue(wideBoxFit.totalHeight <= 118f)

        // 2. Narrow tall box: breaks single word into multiple lines going downward instead of shrinking into 1 tiny line
        val narrowTallFit = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "BAAAMMM",
            minSize = 12f,
            maxSize = TextLayoutEngine.computeMaxAllowedHorizontalFontSize(
                cleanText = "BAAAMMM",
                maxAvailableHeight = 240f,
                estimatedOriginalFontSize = 20f,
                useCharacterWrapping = true
            ),
            maxWidth = 70f,
            maxHeight = 240f,
            useCharacterWrapping = true,
            measureAtFontSize = proportionalMeasurer
        )
        assertTrue("Narrow box must wrap single word into multiple lines downwards (${narrowTallFit.lines})", narrowTallFit.lines.size >= 3)
        assertTrue(
            "Broken word lines before final line should carry trailing hyphen (${narrowTallFit.lines})",
            narrowTallFit.lines.dropLast(1).all { it.endsWith("-") }
        )
        assertEquals(
            "BAAAMMM",
            narrowTallFit.lines.mapIndexed { idx, line ->
                if (idx < narrowTallFit.lines.lastIndex) line.removeSuffix("-") else line
            }.joinToString("")
        )
        assertTrue("Font should stay large while stacking downwards (${narrowTallFit.fontSize})", narrowTallFit.fontSize > 25f)
        assertTrue(narrowTallFit.totalWidth <= 70f * 1.05f)
        assertTrue(narrowTallFit.totalHeight <= 240f)

        // 3. Narrowed multi-word phrase: breaks at character boundary ignoring spaces and wraps downward
        val multiWordNarrowFit = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "OH MY GOD",
            minSize = 12f,
            maxSize = TextLayoutEngine.computeMaxAllowedHorizontalFontSize(
                cleanText = "OH MY GOD",
                maxAvailableHeight = 150f,
                estimatedOriginalFontSize = 20f,
                useCharacterWrapping = true
            ),
            maxWidth = 90f,
            maxHeight = 150f,
            useCharacterWrapping = true,
            measureAtFontSize = proportionalMeasurer
        )
        assertTrue("Multi-word narrowed box should wrap downward (${multiWordNarrowFit.lines})", multiWordNarrowFit.lines.size >= 2)
        assertTrue(multiWordNarrowFit.totalWidth <= 90f * 1.05f)
        assertTrue(multiWordNarrowFit.totalHeight <= 150f)
    }

    @Test
    fun computeMaxAllowedHorizontalFontSize_unlocksHeightForCharacterWrapButKeepsDialogueCapped() {
        val dialogueCap = TextLayoutEngine.computeMaxAllowedHorizontalFontSize(
            cleanText = "ONE TWO THREE FOUR",
            maxAvailableHeight = 200f,
            estimatedOriginalFontSize = 20f,
            useCharacterWrapping = false
        )
        val mangoCap = TextLayoutEngine.computeMaxAllowedHorizontalFontSize(
            cleanText = "ONE TWO THREE FOUR",
            maxAvailableHeight = 200f,
            estimatedOriginalFontSize = 20f,
            useCharacterWrapping = true
        )
        assertEquals(30f, dialogueCap, 0.01f)
        assertEquals(200f / 1.18f, mangoCap, 0.01f)
    }

    @Test
    fun resolveEffectiveHyphenWrap_allowsButtonOverrideForAnyFont() {
        assertFalse(TextLayoutEngine.resolveEffectiveHyphenWrap(null, CustomFontFamily.SYSTEM_DEFAULT, null))
        assertTrue(TextLayoutEngine.resolveEffectiveHyphenWrap(true, CustomFontFamily.SYSTEM_DEFAULT, null))
        assertTrue(TextLayoutEngine.resolveEffectiveHyphenWrap(true, CustomFontFamily.SYSTEM_DEFAULT, "imported.ttf"))

        assertTrue(TextLayoutEngine.resolveEffectiveHyphenWrap(null, CustomFontFamily.MANGO, null))
        assertFalse(TextLayoutEngine.resolveEffectiveHyphenWrap(false, CustomFontFamily.MANGO, null))
    }

    @Test
    fun searchOptimalHorizontalLayout_respectsLineSpacingLetterSpacingAndExplicitHyphenWrap() {
        val tight = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "UNBELIEVABLE",
            minSize = 10f,
            maxSize = 36f,
            maxWidth = 80f,
            maxHeight = 260f,
            useCharacterWrapping = true,
            lineSpacingMultiplier = 1.0f,
            letterSpacing = 0f,
            measureAtFontSize = { s, size -> s.length * size * 0.6f }
        )
        val loose = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "UNBELIEVABLE",
            minSize = 10f,
            maxSize = 36f,
            maxWidth = 80f,
            maxHeight = 260f,
            useCharacterWrapping = true,
            lineSpacingMultiplier = 1.80f,
            letterSpacing = 0.20f,
            measureAtFontSize = { s, size -> s.length * size * (0.6f + 0.20f) }
        )

        assertTrue("Hyphen wrap enabled must split long word (${tight.lines})", tight.lines.size >= 2)
        assertTrue(tight.lines.dropLast(1).all { it.endsWith("-") })
        assertEquals(tight.fontSize * 1.0f, tight.lineHeights.first(), 0.01f)
        assertEquals(loose.fontSize * 1.80f, loose.lineHeights.first(), 0.01f)
        assertEquals(1.80f, loose.lineSpacingMultiplier, 0.001f)
        assertEquals(0.20f, loose.letterSpacing, 0.001f)
        assertTrue("Wider letter spacing & line height must downscale fitted size (${loose.fontSize} < ${tight.fontSize})", loose.fontSize < tight.fontSize)

        val defaultAllowance = TextLayoutEngine.computeStrokeAllowance(24f, disableFontBorder = false, outlineWidthRatio = null)
        val thickAllowance = TextLayoutEngine.computeStrokeAllowance(24f, disableFontBorder = false, outlineWidthRatio = 0.70f)
        assertTrue("Custom thick outline must reserve larger padding ($thickAllowance > $defaultAllowance)", thickAllowance > defaultAllowance)

        assertEquals(1.15f, TextLayoutEngine.computeVerticalCharStepMultiplier(0f), 0.001f)
        assertTrue(TextLayoutEngine.computeVerticalCharStepMultiplier(0.20f) > 1.35f)
        assertTrue(TextLayoutEngine.computeVerticalCharStepMultiplier(-0.08f) < 1.10f)
    }

    @Test
    fun searchOptimalCascadeLayout_fitsLargeStackedSfxInsideNarrowTallBox() {
        val word = "SPOOOGE" // 7 chars
        val horizontalResult = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = word,
            minSize = 10f,
            maxSize = 60f,
            maxWidth = 70f,
            maxHeight = 280f,
            useCharacterWrapping = false,
            measureAtFontSize = { s, size -> s.length * size * 0.62f }
        )
        val cascadeResult = TextLayoutEngine.searchOptimalCascadeLayout(
            text = word,
            minSize = 10f,
            maxSize = 75f,
            maxWidth = 70f,
            maxHeight = 280f,
            jitterAmount = 0.45f,
            jitterSeed = 42,
            measureCascadeAtSize = { size ->
                val charW = size * 0.72f
                val stepY = size * 0.78f
                charW to (stepY * word.length)
            }
        )

        assertEquals(TextFlowMode.CASCADE, cascadeResult.flowMode)
        assertTrue(
            "Cascade SFX stack (${cascadeResult.fontSize}) should scale substantially larger than horizontal single-line (${horizontalResult.fontSize})",
            cascadeResult.fontSize > horizontalResult.fontSize * 2f
        )
        assertTrue(cascadeResult.totalWidth * 1.07f <= 70f * 1.05f)
        assertTrue(cascadeResult.totalHeight <= 280f * 1.02f)
    }

    @Test
    fun computeGlyphJitterTransform_isDeterministicAndZeroAtZeroIntensity() {
        val off = MangaTextDrawHelper.computeGlyphJitterTransform(
            seed = 777,
            lineIdx = 0,
            glyphIdx = 2,
            fontSize = 32f,
            jitterAmount = 0f
        )
        assertEquals(0f, off.rotDeg, 0.0001f)
        assertEquals(0f, off.shiftPrimary, 0.0001f)
        assertEquals(0f, off.shiftOrthogonal, 0.0001f)
        assertEquals(1f, off.scaleX, 0.0001f)
        assertEquals(1f, off.scaleY, 0.0001f)

        val a1 = MangaTextDrawHelper.computeGlyphJitterTransform(777, 0, 2, 32f, 0.75f)
        val a2 = MangaTextDrawHelper.computeGlyphJitterTransform(777, 0, 2, 32f, 0.75f)
        val b = MangaTextDrawHelper.computeGlyphJitterTransform(777, 0, 3, 32f, 0.75f)
        val diffSeed = MangaTextDrawHelper.computeGlyphJitterTransform(888, 0, 2, 32f, 0.75f)

        assertEquals(a1, a2)
        assertNotEquals(a1, b)
        assertNotEquals(a1, diffSeed)
        assertTrue(kotlin.math.abs(a1.rotDeg) in 0f..14f)
        assertTrue(a1.scaleX in 0.80f..1.20f)
        assertTrue(a1.scaleY in 0.80f..1.20f)
    }

    @Test
    fun searchOptimalHorizontalLayout_recordsHardParagraphEndIndicesForJustify() {
        val result = TextLayoutEngine.searchOptimalHorizontalLayout(
            text = "First line wrapped nicely here\nSecond paragraph",
            minSize = 16f,
            maxSize = 16f,
            maxWidth = 170f,
            maxHeight = 200f,
            measureAtFontSize = { s, size -> s.length * size * 0.6f }
        )

        assertTrue(result.lines.size >= 3)
        assertTrue(result.paragraphEndIndices.contains(result.lines.lastIndex))
        val firstParaEnd = result.paragraphEndIndices.minOrNull()!!
        assertTrue(
            "Explicit newline paragraph end index ($firstParaEnd) should be tracked before final line (${result.lines})",
            firstParaEnd < result.lines.lastIndex
        )
    }
}
