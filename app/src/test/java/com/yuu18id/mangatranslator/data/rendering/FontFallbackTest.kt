package com.yuu18id.mangatranslator.data.rendering

import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val mangoCoverage = resolveFontFile(FontManager.assetPathFor(CustomFontFamily.MANGO))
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
        val mangoCoverage = resolveFontFile(FontManager.assetPathFor(CustomFontFamily.MANGO))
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
}
