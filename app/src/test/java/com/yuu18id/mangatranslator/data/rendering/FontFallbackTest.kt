package com.yuu18id.mangatranslator.data.rendering

import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FontFallbackTest {

    private fun resolveFontFile(assetPath: String): File {
        val candidates = listOf(
            File("src/main/assets/$assetPath"),
            File("app/src/main/assets/$assetPath")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate asset $assetPath from ${File(".").absolutePath}")
    }

    @Test
    fun openTypeCmapReader_parsesMangoAndYourHighschoolCrushCoverageAccurately() {
        val mangoCoverage = resolveFontFile(requireNotNull(FontManager.assetPathFor(CustomFontFamily.MANGO)))
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }

        assertTrue(mangoCoverage.hasCodePoint('A'.code))
        assertTrue(mangoCoverage.hasCodePoint('z'.code))
        assertTrue(mangoCoverage.hasCodePoint('0'.code))
        assertTrue(mangoCoverage.hasCodePoint('9'.code))
        assertFalse(mangoCoverage.hasCodePoint('@'.code))
        assertFalse(mangoCoverage.hasCodePoint('#'.code))
        assertFalse(mangoCoverage.hasCodePoint('%'.code))
        assertFalse(mangoCoverage.hasCodePoint(0x2605)) // ★
        assertFalse(mangoCoverage.hasCodePoint(0x1F4A2)) // 💢

        val crushCoverage = resolveFontFile(FontManager.MANGO_FALLBACK_ASSET_PATH)
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }

        assertTrue(crushCoverage.hasCodePoint('!'.code))
        assertTrue(crushCoverage.hasCodePoint('?'.code))
        assertTrue(crushCoverage.hasCodePoint('@'.code))
        assertTrue(crushCoverage.hasCodePoint('#'.code))
        assertTrue(crushCoverage.hasCodePoint('%'.code))
        assertTrue(crushCoverage.hasCodePoint('&'.code))
        assertTrue(crushCoverage.hasCodePoint('~'.code))
        assertTrue(crushCoverage.hasCodePoint(0x2014)) // —
        assertTrue(crushCoverage.hasCodePoint(0x2019)) // ’
        assertTrue(crushCoverage.hasCodePoint(0x2026)) // …
        assertTrue(crushCoverage.hasCodePoint(0x2661)) // ♡
        assertTrue(crushCoverage.hasCodePoint(0x2665)) // ♥
        assertTrue(crushCoverage.hasCodePoint(0x2605)) // ★
        assertTrue(crushCoverage.hasCodePoint(0x266A)) // ♪
        assertTrue(crushCoverage.hasCodePoint(0x1F4A2)) // 💢 (format 12)
        assertFalse(crushCoverage.hasCodePoint(0x2764)) // ❤
    }

    @Test
    fun segmentLineForFontFallback_keepsLettersAndDigitsInMangoAndRoutesSymbolsAndHeartsToFallback() {
        val mangoCoverage = resolveFontFile(requireNotNull(FontManager.assetPathFor(CustomFontFamily.MANGO)))
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }
        val crushCoverage = resolveFontFile(FontManager.MANGO_FALLBACK_ASSET_PATH)
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }

        val runs1 = MangaTextDrawHelper.segmentLineRuns(
            line = "BOOM123!?",
            primaryCoverage = mangoCoverage,
            fallbackCoverage = crushCoverage
        )
        assertEquals(
            listOf(
                MangaTextDrawHelper.TextRun("BOOM123", useFallbackFont = false),
                MangaTextDrawHelper.TextRun("!?", useFallbackFont = true)
            ),
            runs1
        )

        val runsHearts = MangaTextDrawHelper.segmentLineRuns(
            line = "SUKI ♡♥❤❤️ 100%",
            primaryCoverage = mangoCoverage,
            fallbackCoverage = crushCoverage
        )
        assertEquals(
            listOf(
                MangaTextDrawHelper.TextRun("SUKI ", useFallbackFont = false),
                MangaTextDrawHelper.TextRun("♡♥♥♥", useFallbackFont = true),
                MangaTextDrawHelper.TextRun(" 100", useFallbackFont = false),
                MangaTextDrawHelper.TextRun("%", useFallbackFont = true)
            ),
            runsHearts
        )

        val runsSurrogateAndAccents = MangaTextDrawHelper.segmentLineRuns(
            line = "WHOA💢 ñĀ",
            primaryCoverage = mangoCoverage,
            fallbackCoverage = crushCoverage
        )
        assertEquals(
            listOf(
                MangaTextDrawHelper.TextRun("WHOA", useFallbackFont = false),
                MangaTextDrawHelper.TextRun("💢", useFallbackFont = true),
                MangaTextDrawHelper.TextRun(" ñ", useFallbackFont = false),
                MangaTextDrawHelper.TextRun("Ā", useFallbackFont = true)
            ),
            runsSurrogateAndAccents
        )

        assertEquals(
            emptyList<MangaTextDrawHelper.TextRun>(),
            MangaTextDrawHelper.segmentLineRuns("", mangoCoverage, crushCoverage)
        )
        assertEquals(
            listOf(
                MangaTextDrawHelper.TextRun("2026", useFallbackFont = false),
                MangaTextDrawHelper.TextRun("~!?", useFallbackFont = true),
                MangaTextDrawHelper.TextRun(" ", useFallbackFont = false),
                MangaTextDrawHelper.TextRun("…", useFallbackFont = true)
            ),
            MangaTextDrawHelper.segmentLineRuns("2026~!? …", mangoCoverage, crushCoverage)
        )
        assertEquals(
            listOf(MangaTextDrawHelper.TextRun("♡♥♥", useFallbackFont = true)),
            MangaTextDrawHelper.segmentLineRuns("♡♥❤", mangoCoverage, crushCoverage)
        )
    }

    @Test
    fun `OpenTypeNameReader reads Mango and fallback family names and rejects invalid bytes`() {
        val assetsRoot = listOf("src/main/assets", "app/src/main/assets")
            .map { java.io.File(it) }
            .firstOrNull { java.io.File(it, "fonts/Mango.otf").exists() }
            ?: error("Could not locate app assets directory")

        val mangoFile = java.io.File(assetsRoot, "fonts/Mango.otf")
        val crushFile = java.io.File(assetsRoot, "fonts/YourHighschoolCrush-Regular.otf")
        val mangoBytes = mangoFile.readBytes()
        val crushBytes = crushFile.readBytes()

        assertTrue(OpenTypeNameReader.isValidSfntHeader(mangoBytes))
        assertTrue(OpenTypeNameReader.isValidSfntHeader(crushBytes))
        assertEquals("Mango", OpenTypeNameReader.readFamilyName(mangoBytes))
        assertEquals(OpenTypeNameReader.readFamilyName(mangoBytes), OpenTypeNameReader.readFamilyName(mangoFile))
        assertFalse(OpenTypeNameReader.readFamilyName(crushBytes).isNullOrBlank())
        assertEquals(OpenTypeNameReader.readFamilyName(crushBytes), OpenTypeNameReader.readFamilyName(crushFile))

        assertFalse(OpenTypeNameReader.isValidSfntHeader(ByteArray(0)))
        assertFalse(OpenTypeNameReader.isValidSfntHeader("not a font file".toByteArray()))
        assertNull(OpenTypeNameReader.readFamilyName("not a font file".toByteArray()))
        assertNull(OpenTypeNameReader.readFamilyName(ByteArray(32)))
        assertNull(OpenTypeNameReader.readFamilyName(java.io.File(assetsRoot, "fonts/does_not_exist.otf")))
    }

    @Test
    fun `CustomFontFamily fromStoredName maps legacy bundled fonts to SYSTEM_DEFAULT`() {
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, CustomFontFamily.fromStoredName(null))
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, CustomFontFamily.fromStoredName(""))
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, CustomFontFamily.fromStoredName("WILD_WORDS"))
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, CustomFontFamily.fromStoredName("BADABOOM"))
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, CustomFontFamily.fromStoredName("SYSTEM_DEFAULT"))
        assertEquals(CustomFontFamily.MANGO, CustomFontFamily.fromStoredName("MANGO"))
    }

    @Test
    fun mangoFallbackSizeScale_matchesOpticalCapHeightRatioAndCompensatesLetterSpacing() {
        assertEquals(1.45f, FontManager.MANGO_FALLBACK_SIZE_SCALE, 0.001f)

        val mangoCoverage = resolveFontFile(requireNotNull(FontManager.assetPathFor(CustomFontFamily.MANGO)))
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }
        val crushCoverage = resolveFontFile(FontManager.MANGO_FALLBACK_ASSET_PATH)
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }

        val specs = MangaTextDrawHelper.buildFallbackRunPaintSpecs(
            line = "BOOM123!? ♡",
            baseFontSize = 40f,
            baseLetterSpacing = 0.145f,
            primaryCoverage = mangoCoverage,
            fallbackCoverage = crushCoverage,
            fallbackSizeScale = FontManager.MANGO_FALLBACK_SIZE_SCALE
        )

        assertEquals(4, specs.size)
        // "BOOM123" -> primary 1.0x
        assertFalse(specs[0].useFallbackFont)
        assertEquals(40f, specs[0].effectiveFontSize, 0.001f)
        assertEquals(0.145f, specs[0].effectiveLetterSpacing, 0.0001f)
        // "!?" -> fallback 1.45x, letterSpacing divided by 1.45 so pixel tracking stays identical
        assertTrue(specs[1].useFallbackFont)
        assertEquals(58f, specs[1].effectiveFontSize, 0.001f)
        assertEquals(0.10f, specs[1].effectiveLetterSpacing, 0.0005f)
        // " " -> primary 1.0x
        assertFalse(specs[2].useFallbackFont)
        assertEquals(40f, specs[2].effectiveFontSize, 0.001f)
        // "♡" -> fallback 1.45x
        assertTrue(specs[3].useFallbackFont)
        assertEquals(58f, specs[3].effectiveFontSize, 0.001f)
    }

    @Test
    fun textFontFallback_helpersGuardInvalidScaleAndKeepZeroSpacingZero() {
        assertEquals(29f, TextFontFallback.resolveScaledTextSize(20f, 1.45f), 0.001f)
        assertEquals(20f, TextFontFallback.resolveScaledTextSize(20f, 1.0f), 0.001f)
        assertEquals(20f, TextFontFallback.resolveScaledTextSize(20f, 0f), 0.001f)
        assertEquals(20f, TextFontFallback.resolveScaledTextSize(20f, -1f), 0.001f)

        assertEquals(0f, TextFontFallback.resolveCompensatedLetterSpacing(0f, 1.45f), 0.0001f)
        assertEquals(-0.10f, TextFontFallback.resolveCompensatedLetterSpacing(-0.145f, 1.45f), 0.0005f)
        assertEquals(0.05f, TextFontFallback.resolveCompensatedLetterSpacing(0.05f, 0f), 0.0001f)
    }

    @Test
    fun computeCascadeMetrics_scalesFallbackGlyphMeasurementWhileKeepingPrimaryUnscaled() {
        val mangoCoverage = resolveFontFile(requireNotNull(FontManager.assetPathFor(CustomFontFamily.MANGO)))
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }
        val crushCoverage = resolveFontFile(FontManager.MANGO_FALLBACK_ASSET_PATH)
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }
        val fallback = TextFontFallback(
            primaryCoverage = mangoCoverage,
            fallbackTypeface = android.graphics.Typeface.DEFAULT,
            fallbackCoverage = crushCoverage,
            fallbackSizeScale = FontManager.MANGO_FALLBACK_SIZE_SCALE
        )

        val recordedSizes = mutableListOf<Pair<String, Float>>()
        val paint = android.graphics.Paint()
        MangaTextDrawHelper.computeCascadeMetrics(
            text = "A!♡",
            textPaint = paint,
            maxSpanWidth = 200f,
            lineSpacingMultiplier = 1.18f,
            letterSpacing = 0f,
            jitterAmount = 0f,
            jitterSeed = 0,
            fontFallback = fallback,
            baseFontSizeOverride = 30f,
            fallbackGlyphBoxMeasure = { unit, size ->
                recordedSizes.add(unit to size)
                (size * 0.6f) to (size * 0.8f)
            }
        )

        assertEquals(3, recordedSizes.size)
        assertEquals("A", recordedSizes[0].first)
        assertEquals(30f, recordedSizes[0].second, 0.01f)
        assertEquals("!", recordedSizes[1].first)
        assertEquals(43.5f, recordedSizes[1].second, 0.01f)
        assertEquals("♡", recordedSizes[2].first)
        assertEquals(43.5f, recordedSizes[2].second, 0.01f)
    }

    @Test
    fun verticalLayout_scalesFallbackCodePointsDuringWrapAndHeightEstimation() {
        val mangoCoverage = resolveFontFile(requireNotNull(FontManager.assetPathFor(CustomFontFamily.MANGO)))
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }
        val crushCoverage = resolveFontFile(FontManager.MANGO_FALLBACK_ASSET_PATH)
            .inputStream()
            .use { OpenTypeCmapReader.readCoverage(it) }
        val fallback = TextFontFallback(
            primaryCoverage = mangoCoverage,
            fallbackTypeface = null,
            fallbackCoverage = crushCoverage,
            fallbackSizeScale = FontManager.MANGO_FALLBACK_SIZE_SCALE
        )

        val baseSize = 20f
        val step = 1.15f
        val primaryOnlyH = TextLayoutEngine.estimateVerticalLineHeight("AAA", baseSize, step, fallback)
        val withFallbackH = TextLayoutEngine.estimateVerticalLineHeight("A!♡", baseSize, step, fallback)

        val expectedPrimaryH = 3f * baseSize * step
        val expectedFallbackH = (baseSize + 2f * baseSize * 1.45f) * step
        assertEquals(expectedPrimaryH, primaryOnlyH, 0.01f)
        assertEquals(expectedFallbackH, withFallbackH, 0.01f)
        assertTrue(withFallbackH > primaryOnlyH)

        // Wrap height that fits 3 primary chars (69f) must wrap 3 fallback chars (~100.05f) into 2 columns
        val wrappedPrimary = TextLayoutEngine.wrapVerticalLines("AAA", baseSize, 70f, step, fallback)
        val wrappedFallback = TextLayoutEngine.wrapVerticalLines("!?♡", baseSize, 70f, step, fallback)
        assertEquals(listOf("AAA"), wrappedPrimary)
        assertEquals(2, wrappedFallback.size)
        assertEquals("!?", wrappedFallback[0])
        assertEquals("♡", wrappedFallback[1])
    }
}
