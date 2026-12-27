package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.data.local.model.TextBlockDto
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

class RenderEditorStateTest {

    @Test
    fun rotatedBy_updatesAngleWithoutShiftingCenterAndSnapsNearZero() {
        val block = EditableRenderBlock(
            id = 1,
            originalText = "ドン！",
            translatedText = "BAM!",
            bounds = RectF(100f, 170f, 300f, 230f) // 200x60 centered at (200, 200)
        )

        val rotated = block.rotatedBy(45f)
        assertEquals(45f, rotated.angle, 0.01f)
        assertEquals(200f, rotated.center().x, 0.01f)
        assertEquals(200f, rotated.center().y, 0.01f)
        assertEquals(200f, rotated.bounds.width(), 0.01f)
        assertEquals(60f, rotated.bounds.height(), 0.01f)

        val wrapped = block.rotatedBy(170f).rotatedBy(20f)
        assertEquals(-170f, wrapped.angle, 0.01f)

        val snapped = block.rotatedBy(15f).rotatedBy(-14.5f)
        assertEquals(0f, snapped.angle, 0.01f)
    }

    @Test
    fun rotationHandlePoint_staysPerpendicularOutwardFromTopEdge() {
        val block = EditableRenderBlock(
            id = 1,
            originalText = "a",
            translatedText = "a",
            bounds = RectF(100f, 100f, 200f, 160f) // center=(150,130), halfH=30
        )

        val h0 = block.rotationHandlePoint(30f)
        assertEquals(150f, h0.x, 0.01f)
        assertEquals(70f, h0.y, 0.01f)

        val h90 = block.rotatedBy(90f).rotationHandlePoint(30f)
        assertEquals(130f, h90.y, 0.05f)
        assertEquals(150f + 60f, h90.x, 0.05f)

        val h180 = block.rotatedBy(180f).rotationHandlePoint(30f)
        assertEquals(150f, h180.x, 0.05f)
        assertEquals(130f + 60f, h180.y, 0.05f)
    }

    @Test
    fun containsPoint_checksRotatedLocalBoundsAccurately() {
        val rotated = EditableRenderBlock(
            id = 1,
            originalText = "SFX",
            translatedText = "WHOOSH",
            bounds = RectF(100f, 180f, 300f, 220f), // 200x40 centered at (200, 200)
            angle = 45f
        )

        assertTrue(rotated.containsPoint(200f, 200f))
        val d = 50f * cos(Math.toRadians(45.0)).toFloat()
        assertTrue(rotated.containsPoint(200f + d, 200f + d))

        // Inside inflated AABB, but clearly outside perpendicular strip
        assertFalse(rotated.containsPoint(255f, 145f))
    }

    @Test
    fun resizeCornerOriented_pinsOppositeWorldCornerWithoutCenterDrift() {
        val rotated = EditableRenderBlock(
            id = 1,
            originalText = "BAM",
            translatedText = "BAM!",
            bounds = RectF(200f, 270f, 400f, 330f), // 200x60 at (300,300)
            customFontSize = 24f,
            angle = 45f
        )
        val anchorWorldBefore = rotated.worldCorners()[0]
        val (u, v) = Quadrilateral.localAxes(45f)
        val draggedWorld = PointF(
            anchorWorldBefore.x + 260f * u.x + 100f * v.x,
            anchorWorldBefore.y + 260f * u.y + 100f * v.y
        )

        val resized = rotated.resizeCornerOriented(
            cornerIndex = 2,
            newWorldPt = draggedWorld,
            boundW = 800f,
            boundH = 800f
        )

        assertEquals(45f, resized.angle, 0.01f)
        assertNull("Resizing must reset customFontSize for dynamic refit", resized.customFontSize)
        assertEquals(260f, resized.bounds.width(), 0.2f)
        assertEquals(100f, resized.bounds.height(), 0.2f)

        val anchorWorldAfter = resized.worldCorners()[0]
        assertEquals(anchorWorldBefore.x, anchorWorldAfter.x, 0.1f)
        assertEquals(anchorWorldBefore.y, anchorWorldAfter.y, 0.1f)

        val clamped = rotated.resizeCornerOriented(
            cornerIndex = 2,
            newWorldPt = PointF(1500f, 1500f),
            boundW = 600f,
            boundH = 600f
        )
        assertEquals(45f, clamped.angle, 0.01f)
        for (pt in clamped.worldCorners()) {
            assertTrue("x=${pt.x} must stay within image bounds", pt.x in -0.05f..600.05f)
            assertTrue("y=${pt.y} must stay within image bounds", pt.y in -0.05f..600.05f)
        }
    }

    @Test
    fun toTextBlock_preservesRotatedQuadAndAngleWhenLinesEmpty() {
        val block = EditableRenderBlock(
            id = 1,
            originalText = "ドン",
            translatedText = "BOOM",
            bounds = RectF(100f, 100f, 300f, 160f),
            angle = 35f
        )
        val textBlock = block.toTextBlock()
        assertEquals(35f, textBlock.angle, 0.01f)
        assertTrue(textBlock.isManualBounds)
        assertEquals(1, textBlock.lines.size)
        assertEquals(35f, textBlock.lines.first().angle, 0.01f)
        assertEquals(200f, textBlock.lines.first().localWidth(), 0.2f)
        assertEquals(60f, textBlock.lines.first().localHeight(), 0.2f)
    }

    @Test
    fun createManualBlock_andBgColorSerializationRoundTrip() {
        val manual = EditableRenderBlock.createManualBlock(
            id = 5,
            bounds = RectF(40f, 80f, 220f, 180f),
            customBgColor = Color.BLACK,
            customTextColor = Color.WHITE
        ).copy(translatedText = "Added dialogue")

        assertEquals("", manual.originalText)
        assertEquals(Color.BLACK, manual.customBgColor)
        assertEquals(Color.WHITE, manual.customTextColor)
        assertFalse(manual.isVertical)

        val domain = manual.toTextBlock()
        assertEquals(Color.BLACK, domain.customBgColor)
        assertEquals(Color.WHITE, domain.customTextColor)
        assertTrue(domain.isManualBounds)

        val dto = TextBlockDto.fromDomain(domain)
        assertEquals(Color.BLACK, dto.customBgColor)
        val restored = EditableRenderBlock.fromTextBlock(5, dto.toDomain())
        assertEquals(Color.BLACK, restored.customBgColor)
        assertEquals(Color.WHITE, restored.customTextColor)
        assertEquals("Added dialogue", restored.translatedText)
    }

    @Test
    fun sampleMedianRgb_andIsDarkColor_handleLightDarkAndNoisySamples() {
        fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

        val mostlyWhiteWithInk = intArrayOf(
            argb(252, 252, 252), Color.WHITE, Color.BLACK, Color.WHITE,
            argb(250, 250, 250), Color.WHITE, Color.BLACK, Color.WHITE
        )
        assertEquals(Color.WHITE, EditableRenderBlock.sampleMedianRgb(mostlyWhiteWithInk))
        assertFalse(EditableRenderBlock.isDarkColor(Color.WHITE))

        val darkBalloon = intArrayOf(
            argb(10, 10, 12), Color.BLACK, Color.WHITE, argb(12, 12, 12),
            Color.BLACK, argb(8, 8, 8), Color.BLACK
        )
        assertEquals(Color.BLACK, EditableRenderBlock.sampleMedianRgb(darkBalloon))
        assertTrue(EditableRenderBlock.isDarkColor(Color.BLACK))

        val midGrey = intArrayOf(
            argb(140, 145, 150), argb(140, 145, 150), argb(140, 145, 150), Color.BLACK
        )
        assertEquals(argb(140, 145, 150), EditableRenderBlock.sampleMedianRgb(midGrey))
        assertFalse(EditableRenderBlock.isDarkColor(argb(140, 145, 150)))
    }

    @Test
    fun resetRotation_clearsAngleAndClampsBoundsWithinImage() {
        val tilted = EditableRenderBlock(
            id = 1,
            originalText = "おはよう",
            translatedText = "Good morning",
            bounds = RectF(130f, 110f, 170f, 290f), // 40x180 centered at (150, 200)
            angle = -28f
        )
        val reset = tilted.resetRotation(boundW = 800f, boundH = 800f)
        assertEquals(0f, reset.angle, 0.01f)
        assertEquals(40f, reset.bounds.width(), 0.01f)
        assertEquals(180f, reset.bounds.height(), 0.01f)
        assertEquals(150f, reset.center().x, 0.01f)
        assertEquals(200f, reset.center().y, 0.01f)

        val edgeTilted = EditableRenderBlock(
            id = 2,
            originalText = "a",
            translatedText = "a",
            bounds = RectF(-10f, -5f, 40f, 75f), // 50x80 slightly past top-left edge
            angle = 45f
        )
        val clampedReset = edgeTilted.resetRotation(boundW = 400f, boundH = 400f)
        assertEquals(0f, clampedReset.angle, 0.01f)
        assertEquals(0f, clampedReset.bounds.left, 0.01f)
        assertEquals(0f, clampedReset.bounds.top, 0.01f)
        assertEquals(50f, clampedReset.bounds.width(), 0.01f)
        assertEquals(80f, clampedReset.bounds.height(), 0.01f)
    }

    @Test
    fun allFontFamilies_resolveExistingUniqueAssetsAndRoundTripThroughDto() {
        assertEquals(2, CustomFontFamily.entries.size)
        assertEquals("Default", CustomFontFamily.SYSTEM_DEFAULT.displayName)
        assertNull(FontManager.assetPathFor(CustomFontFamily.SYSTEM_DEFAULT))
        assertEquals("Mango", CustomFontFamily.MANGO.displayName)
        assertEquals("fonts/Mango.otf", FontManager.assetPathFor(CustomFontFamily.MANGO))

        val assetPaths = CustomFontFamily.entries.mapNotNull { FontManager.assetPathFor(it) }
        assertEquals("Each font family must map to a unique asset file", assetPaths.size, assetPaths.distinct().size)

        val assetsRoot = listOf(
            java.io.File("src/main/assets"),
            java.io.File("app/src/main/assets")
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate main assets directory from ${java.io.File(".").absolutePath}")

        for (path in assetPaths) {
            val fontFile = java.io.File(assetsRoot, path)
            assertTrue("Missing font asset file: ${fontFile.path}", fontFile.isFile && fontFile.length() > 0L)
        }

        for (family in CustomFontFamily.entries) {
            val block = EditableRenderBlock(
                id = 7,
                originalText = "ドゴォ",
                translatedText = "KABOOM!",
                bounds = RectF(50f, 60f, 250f, 140f),
                customFontFamily = family
            )
            val restored = EditableRenderBlock.fromTextBlock(
                7,
                TextBlockDto.fromDomain(block.toTextBlock()).toDomain()
            )
            assertEquals(family, restored.customFontFamily)
        }
    }

    @Test
    fun withUppercaseAndLowercase_transformTextAndDetectCaseStates() {
        val mixed = EditableRenderBlock(
            id = 10,
            originalText = "ドン！",
            translatedText = "Boom! Hello ♡ 123",
            bounds = RectF(0f, 0f, 200f, 80f),
            customFontSize = 24f
        )
        assertFalse(mixed.isAllUppercase())
        assertFalse(mixed.isAllLowercase())

        val upper = mixed.withUppercase()
        assertEquals("BOOM! HELLO ♡ 123", upper.translatedText)
        assertEquals(24f, upper.customFontSize)
        assertTrue(upper.isAllUppercase())
        assertFalse(upper.isAllLowercase())

        val lower = upper.withLowercase()
        assertEquals("boom! hello ♡ 123", lower.translatedText)
        assertEquals(24f, lower.customFontSize)
        assertFalse(lower.isAllUppercase())
        assertTrue(lower.isAllLowercase())

        val symbolsOnly = mixed.copy(translatedText = "!! ♡ 123")
        assertFalse(symbolsOnly.isAllUppercase())
        assertFalse(symbolsOnly.isAllLowercase())

        val uncasedJapanese = mixed.copy(translatedText = "ドン！")
        assertFalse(uncasedJapanese.isAllUppercase())
        assertFalse(uncasedJapanese.isAllLowercase())
    }

    @Test
    fun outlineToggle_roundTripsThroughTextBlockDtoAndPreservesLegacyDefaults() {
        val json = Json { ignoreUnknownKeys = true }

        val enabledByDefault = EditableRenderBlock(
            id = 11,
            originalText = "こんにちは",
            translatedText = "Hello",
            bounds = RectF(0f, 0f, 180f, 90f)
        )
        assertTrue(enabledByDefault.isOutlineEnabled)

        val disabledBlock = enabledByDefault.copy(isOutlineEnabled = false)
        val domainDisabled = disabledBlock.toTextBlock()
        assertEquals(false, domainDisabled.customOutlineEnabled)
        assertFalse(domainDisabled.isOutlineEffective(disableFontBorder = false))
        assertFalse(domainDisabled.isOutlineEffective(disableFontBorder = true))

        val encoded = json.encodeToString(listOf(TextBlockDto.fromDomain(domainDisabled)))
        val decoded = json.decodeFromString<List<TextBlockDto>>(encoded).single().toDomain()
        assertEquals(false, decoded.customOutlineEnabled)
        assertFalse(EditableRenderBlock.fromTextBlock(11, decoded).isOutlineEnabled)

        // Legacy DTO JSON without customOutlineEnabled field must default to enabled
        val legacyJson = """[{"text":"こんにちは","translatedText":"Hello","left":0.0,"top":0.0,"right":180.0,"bottom":90.0}]"""
        val legacyDomain = json.decodeFromString<List<TextBlockDto>>(legacyJson).single().toDomain()
        assertNull(legacyDomain.customOutlineEnabled)
        assertTrue(legacyDomain.isOutlineEffective(disableFontBorder = false))
        assertFalse(legacyDomain.isOutlineEffective(disableFontBorder = true))
        assertTrue(EditableRenderBlock.fromTextBlock(12, legacyDomain).isOutlineEnabled)

        // Manual block defaults to outline enabled and respects explicit false
        val manualDefault = EditableRenderBlock.createManualBlock(
            id = 13,
            bounds = RectF(10f, 10f, 120f, 60f)
        )
        assertTrue(manualDefault.isOutlineEnabled)

        // TextBlock equality & hashCode account for customOutlineEnabled
        val blockFalseCopy = domainDisabled.copy(customOutlineEnabled = false)
        val blockTrue = domainDisabled.copy(customOutlineEnabled = true)
        val blockNull = domainDisabled.copy(customOutlineEnabled = null)
        assertEquals(domainDisabled, blockFalseCopy)
        assertEquals(domainDisabled.hashCode(), blockFalseCopy.hashCode())
        assertNotEquals(domainDisabled, blockTrue)
        assertNotEquals(domainDisabled, blockNull)
        assertNotEquals(blockTrue, blockNull)
        assertNotEquals(domainDisabled.hashCode(), blockTrue.hashCode())
        assertEquals(0f, decoded.boundingBox.left, 0.01f)
        assertEquals(180f, decoded.boundingBox.right, 0.01f)

        // Bubble bounds roundtrip via TextBlockDto while preserving legacy JSON defaults
        val withBubble = domainDisabled.copy(bubbleBounds = RectF(10f, 20f, 200f, 150f))
        val encodedBubble = json.encodeToString(listOf(TextBlockDto.fromDomain(withBubble)))
        val decodedBubble = json.decodeFromString<List<TextBlockDto>>(encodedBubble).single().toDomain()
        assertEquals(10f, decodedBubble.bubbleBounds!!.left, 0.01f)
        assertEquals(150f, decodedBubble.bubbleBounds!!.bottom, 0.01f)
        assertNull(legacyDomain.bubbleBounds)
    }

    @Test
    fun importedFontId_roundTripsThroughEditableAndTextBlockDtoAndMapsLegacyFonts() {
        val json = Json { ignoreUnknownKeys = true }

        val customBlock = EditableRenderBlock(
            id = 21,
            originalText = "セリフ",
            translatedText = "Dialogue",
            bounds = RectF(0f, 0f, 160f, 80f),
            customFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
            customImportedFontId = "custom_manga_dialogue.ttf"
        )
        val domainBlock = customBlock.toTextBlock()
        assertEquals("custom_manga_dialogue.ttf", domainBlock.customImportedFontId)

        val encoded = json.encodeToString(listOf(TextBlockDto.fromDomain(domainBlock)))
        val decoded = json.decodeFromString<List<TextBlockDto>>(encoded).single().toDomain()
        assertEquals("custom_manga_dialogue.ttf", decoded.customImportedFontId)

        val restored = EditableRenderBlock.fromTextBlock(21, decoded)
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, restored.customFontFamily)
        assertEquals("custom_manga_dialogue.ttf", restored.customImportedFontId)

        val legacyWildWordsJson = """[{"text":"A","translatedText":"A","left":0.0,"top":0.0,"right":50.0,"bottom":50.0,"customFontFamily":"WILD_WORDS"}]"""
        val legacyBadaboomJson = """[{"text":"B","translatedText":"B","left":0.0,"top":0.0,"right":50.0,"bottom":50.0,"customFontFamily":"BADABOOM"}]"""
        val wildWordsDomain = json.decodeFromString<List<TextBlockDto>>(legacyWildWordsJson).single().toDomain()
        val badaboomDomain = json.decodeFromString<List<TextBlockDto>>(legacyBadaboomJson).single().toDomain()
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, wildWordsDomain.customFontFamily)
        assertNull(wildWordsDomain.customImportedFontId)
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, badaboomDomain.customFontFamily)
        assertNull(badaboomDomain.customImportedFontId)
    }

    @Test
    fun customOutlineColor_roundTripsThroughEditableAndTextBlockDto() {
        val json = Json { ignoreUnknownKeys = true }
        val customRed = 0xFFE53935.toInt()

        val defaultEditable = EditableRenderBlock(
            id = 31,
            originalText = "あ",
            translatedText = "Ah",
            bounds = RectF(0f, 0f, 100f, 50f)
        )
        assertNull(defaultEditable.customOutlineColor)
        assertEquals(android.graphics.Color.WHITE, defaultEditable.getEffectiveStrokeColor())
        assertEquals(
            android.graphics.Color.BLACK,
            defaultEditable.copy(customTextColor = android.graphics.Color.WHITE).getEffectiveStrokeColor()
        )

        val coloredEditable = defaultEditable.copy(
            customTextColor = android.graphics.Color.WHITE,
            customOutlineColor = customRed
        )
        assertEquals(customRed, coloredEditable.getEffectiveStrokeColor())

        val domainColored = coloredEditable.toTextBlock()
        assertEquals(customRed, domainColored.customOutlineColor)
        assertEquals(customRed, domainColored.getEffectiveStrokeColor())
        assertNotEquals(domainColored, domainColored.copy(customOutlineColor = null))
        assertNotEquals(domainColored.hashCode(), domainColored.copy(customOutlineColor = null).hashCode())

        val encoded = json.encodeToString(listOf(TextBlockDto.fromDomain(domainColored)))
        val decoded = json.decodeFromString<List<TextBlockDto>>(encoded).single().toDomain()
        assertEquals(customRed, decoded.customOutlineColor)

        val restored = EditableRenderBlock.fromTextBlock(31, decoded)
        assertEquals(customRed, restored.customOutlineColor)
        assertEquals(customRed, restored.getEffectiveStrokeColor())

        val legacyJson = """[{"text":"あ","translatedText":"Ah","left":0.0,"top":0.0,"right":100.0,"bottom":50.0}]"""
        val legacyDecoded = json.decodeFromString<List<TextBlockDto>>(legacyJson).single().toDomain()
        assertNull(legacyDecoded.customOutlineColor)
        assertNull(legacyDecoded.customOutlineWidthRatio)
        assertNull(legacyDecoded.customLineSpacingMultiplier)
        assertNull(legacyDecoded.customLetterSpacing)
        assertNull(legacyDecoded.customHyphenWrap)
        assertEquals(android.graphics.Color.WHITE, legacyDecoded.getEffectiveStrokeColor())
    }

    @Test
    fun typographyCustomizationFields_roundTripClampAndPreserveEquality() {
        val json = Json { ignoreUnknownKeys = true }
        val thinRatio = TextBlock.outlineWidthRatioFromScale(0.35f) // ~0.098f
        val thickRatio = TextBlock.outlineWidthRatioFromScale(2.50f) // 0.70f

        assertEquals(5.6f, TextBlock.computeEffectiveStrokeWidth(20f, null), 0.01f)
        assertEquals(5.0f, TextBlock.computeEffectiveStrokeWidth(12f, null), 0.01f)
        assertEquals(20f * thinRatio, TextBlock.computeEffectiveStrokeWidth(20f, thinRatio), 0.01f)
        assertTrue("Custom thin ratio must allow stroke < 5.0px", TextBlock.computeEffectiveStrokeWidth(20f, thinRatio) < 3.0f)
        assertEquals(20f * thickRatio, TextBlock.computeEffectiveStrokeWidth(20f, thickRatio), 0.01f)

        val defaultEditable = EditableRenderBlock(
            id = 42,
            originalText = "おっと",
            translatedText = "UNBELIEVABLE",
            bounds = RectF(10f, 20f, 160f, 220f),
            customFontFamily = CustomFontFamily.SYSTEM_DEFAULT
        )
        assertFalse(defaultEditable.isHyphenWrapEffective())
        assertTrue(defaultEditable.copy(customFontFamily = CustomFontFamily.MANGO).isHyphenWrapEffective())
        assertFalse(
            defaultEditable.copy(
                customFontFamily = CustomFontFamily.MANGO,
                customImportedFontId = "comic.ttf"
            ).isHyphenWrapEffective()
        )
        assertTrue(defaultEditable.copy(customHyphenWrap = true).isHyphenWrapEffective())
        assertFalse(
            defaultEditable.copy(
                customFontFamily = CustomFontFamily.MANGO,
                customHyphenWrap = false
            ).isHyphenWrapEffective()
        )

        val customized = defaultEditable.copy(
            customOutlineWidthRatio = thickRatio,
            customLineSpacingMultiplier = 1.65f,
            customLetterSpacing = 0.14f,
            customHyphenWrap = true
        )
        val domain = customized.toTextBlock()
        assertEquals(thickRatio, domain.customOutlineWidthRatio!!, 0.001f)
        assertEquals(1.65f, domain.customLineSpacingMultiplier!!, 0.001f)
        assertEquals(0.14f, domain.customLetterSpacing!!, 0.001f)
        assertEquals(true, domain.customHyphenWrap)

        // Equality & hashCode detect each new field
        assertNotEquals(domain, domain.copy(customOutlineWidthRatio = thinRatio))
        assertNotEquals(domain.hashCode(), domain.copy(customOutlineWidthRatio = thinRatio).hashCode())
        assertNotEquals(domain, domain.copy(customLineSpacingMultiplier = 1.18f))
        assertNotEquals(domain, domain.copy(customLetterSpacing = 0f))
        assertNotEquals(domain, domain.copy(customHyphenWrap = false))

        val encoded = json.encodeToString(listOf(TextBlockDto.fromDomain(domain)))
        val decoded = json.decodeFromString<List<TextBlockDto>>(encoded).single().toDomain()
        val restored = EditableRenderBlock.fromTextBlock(42, decoded)

        assertEquals(thickRatio, restored.customOutlineWidthRatio!!, 0.001f)
        assertEquals(1.65f, restored.customLineSpacingMultiplier!!, 0.001f)
        assertEquals(0.14f, restored.customLetterSpacing!!, 0.001f)
        assertEquals(true, restored.customHyphenWrap)
        assertTrue(restored.isHyphenWrapEffective())
    }

    @Test
    fun applyStyleFrom_copiesOnlySelectedFieldsAndPreservesIdentityGeometry() {
        val source = EditableRenderBlock(
            id = 1,
            originalText = "ソース",
            translatedText = "SOURCE TEXT",
            bounds = RectF(0f, 0f, 100f, 50f),
            customFontSize = 32f,
            customAlignment = TextAlignment.LEFT,
            customFontStyle = CustomFontStyle.BOLD_ITALIC,
            customFontFamily = CustomFontFamily.MANGO,
            customImportedFontId = null,
            customTextColor = Color.RED,
            customBgColor = Color.YELLOW,
            isOutlineEnabled = false,
            customOutlineColor = Color.BLUE,
            customOutlineWidthRatio = 0.45f,
            customLineSpacingMultiplier = 1.4f,
            customLetterSpacing = 0.08f,
            customHyphenWrap = true,
            isVertical = false,
            angle = 12f
        )
        val target = EditableRenderBlock(
            id = 2,
            originalText = "ターゲット",
            translatedText = "TARGET TEXT",
            bounds = RectF(50f, 60f, 250f, 180f),
            customFontSize = 20f,
            customAlignment = TextAlignment.CENTER,
            customFontStyle = CustomFontStyle.NORMAL,
            customFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
            customImportedFontId = "custom.ttf",
            customTextColor = Color.BLACK,
            customBgColor = Color.WHITE,
            isOutlineEnabled = true,
            customOutlineColor = Color.WHITE,
            customOutlineWidthRatio = null,
            customLineSpacingMultiplier = null,
            customLetterSpacing = null,
            customHyphenWrap = false,
            isVertical = true,
            angle = -18f
        )

        val defaultApplied = target.applyStyleFrom(source, StyleApplyOptions())
        assertEquals("TARGET TEXT", defaultApplied.translatedText)
        assertEquals("ターゲット", defaultApplied.originalText)
        assertEquals(20f, defaultApplied.customFontSize)
        assertEquals(50f, defaultApplied.bounds.left, 0.001f)
        assertEquals(60f, defaultApplied.bounds.top, 0.001f)
        assertEquals(250f, defaultApplied.bounds.right, 0.001f)
        assertEquals(180f, defaultApplied.bounds.bottom, 0.001f)
        assertEquals(-18f, defaultApplied.angle, 0.001f)
        assertTrue(defaultApplied.isVertical)
        // Copied by default StyleApplyOptions
        assertEquals(0.45f, defaultApplied.customOutlineWidthRatio!!, 0.001f)
        assertEquals(1.4f, defaultApplied.customLineSpacingMultiplier!!, 0.001f)
        assertEquals(0.08f, defaultApplied.customLetterSpacing!!, 0.001f)
        assertEquals(true, defaultApplied.customHyphenWrap)
        // Not copied by default StyleApplyOptions
        assertTrue(defaultApplied.isOutlineEnabled)
        assertEquals(CustomFontFamily.SYSTEM_DEFAULT, defaultApplied.customFontFamily)
        assertEquals("custom.ttf", defaultApplied.customImportedFontId)
        assertEquals(CustomFontStyle.NORMAL, defaultApplied.customFontStyle)
        assertEquals(TextAlignment.CENTER, defaultApplied.customAlignment)
        assertEquals(Color.BLACK, defaultApplied.customTextColor)
        assertEquals(Color.WHITE, defaultApplied.customBgColor)
        assertEquals(Color.WHITE, defaultApplied.customOutlineColor)

        val allApplied = target.applyStyleFrom(
            source,
            StyleApplyOptions(
                outlineSize = true,
                outlineEnabled = true,
                lineSpacing = true,
                letterSpacing = true,
                hyphenWrap = true,
                fontAndStyle = true,
                alignment = true,
                colors = true
            )
        )
        assertEquals("TARGET TEXT", allApplied.translatedText)
        assertEquals(20f, allApplied.customFontSize)
        assertEquals(-18f, allApplied.angle, 0.001f)
        assertFalse(allApplied.isOutlineEnabled)
        assertEquals(CustomFontFamily.MANGO, allApplied.customFontFamily)
        assertNull(allApplied.customImportedFontId)
        assertEquals(CustomFontStyle.BOLD_ITALIC, allApplied.customFontStyle)
        assertEquals(TextAlignment.LEFT, allApplied.customAlignment)
        assertEquals(Color.RED, allApplied.customTextColor)
        assertEquals(Color.YELLOW, allApplied.customBgColor)
        assertEquals(Color.BLUE, allApplied.customOutlineColor)
    }

    @Test
    fun applyStyleToBlocks_filtersByScopeAndIgnoresEmptyOptions() {
        val source = EditableRenderBlock(
            id = 1,
            originalText = "src",
            translatedText = "src",
            bounds = RectF(0f, 0f, 100f, 50f),
            customFontFamily = CustomFontFamily.MANGO,
            customOutlineWidthRatio = 0.50f,
            isVertical = false
        )
        val sameFontHorizontal = source.copy(id = 2, customOutlineWidthRatio = null, isVertical = false)
        val diffFontHorizontal = source.copy(
            id = 3,
            customFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
            customOutlineWidthRatio = null,
            isVertical = false
        )
        val sameFontVertical = source.copy(id = 4, customOutlineWidthRatio = null, isVertical = true)
        val blocks = listOf(source, sameFontHorizontal, diffFontHorizontal, sameFontVertical)

        val (allUpdated, allCount) = EditableRenderBlock.applyStyleToBlocks(
            blocks = blocks,
            source = source,
            scope = StyleApplyScope.ALL_OTHER,
            options = StyleApplyOptions(outlineSize = true, lineSpacing = false, letterSpacing = false, hyphenWrap = false),
            isVerticalPredicate = { it.isVertical }
        )
        assertEquals(3, allCount)
        assertTrue(allUpdated.all { it.customOutlineWidthRatio == 0.50f })

        val (sameUpdated, sameCount) = EditableRenderBlock.applyStyleToBlocks(
            blocks = blocks,
            source = source,
            scope = StyleApplyScope.SAME_FONT,
            options = StyleApplyOptions(outlineSize = true, lineSpacing = false, letterSpacing = false, hyphenWrap = false),
            isVerticalPredicate = { it.isVertical }
        )
        assertEquals(2, sameCount)
        assertEquals(0.50f, sameUpdated.first { it.id == 2 }.customOutlineWidthRatio!!, 0.001f)
        assertNull(sameUpdated.first { it.id == 3 }.customOutlineWidthRatio)
        assertEquals(0.50f, sameUpdated.first { it.id == 4 }.customOutlineWidthRatio!!, 0.001f)

        val (horizUpdated, horizCount) = EditableRenderBlock.applyStyleToBlocks(
            blocks = blocks,
            source = source,
            scope = StyleApplyScope.HORIZONTAL_ONLY,
            options = StyleApplyOptions(outlineSize = true, lineSpacing = false, letterSpacing = false, hyphenWrap = false),
            isVerticalPredicate = { it.isVertical }
        )
        assertEquals(2, horizCount)
        assertEquals(0.50f, horizUpdated.first { it.id == 2 }.customOutlineWidthRatio!!, 0.001f)
        assertEquals(0.50f, horizUpdated.first { it.id == 3 }.customOutlineWidthRatio!!, 0.001f)
        assertNull(horizUpdated.first { it.id == 4 }.customOutlineWidthRatio)

        val (_, noneCount) = EditableRenderBlock.applyStyleToBlocks(
            blocks = blocks,
            source = source,
            scope = StyleApplyScope.ALL_OTHER,
            options = StyleApplyOptions(
                outlineSize = false,
                outlineEnabled = false,
                lineSpacing = false,
                letterSpacing = false,
                hyphenWrap = false,
                fontAndStyle = false,
                alignment = false,
                colors = false
            ),
            isVerticalPredicate = { it.isVertical }
        )
        assertEquals(0, noneCount)
    }

    @Test
    fun applyPreset_andToStylePreset_roundTripAndRespectIncludeColors() {
        val defaults = TypesetStylePreset.builtInDefaults()
        assertEquals(5, defaults.size)
        assertEquals(5, defaults.map { it.id }.distinct().size)
        val cascadeDefault = defaults.first { it.id == "builtin_sfx_cascade" }
        assertEquals(TextFlowMode.CASCADE, cascadeDefault.resolvedFlowMode())
        assertTrue((cascadeDefault.jitterAmount ?: 0f) > 0.3f)

        val block = EditableRenderBlock(
            id = 5,
            originalText = "元",
            translatedText = "HELLO",
            bounds = RectF(10f, 20f, 150f, 90f),
            customFontSize = 26f,
            customAlignment = TextAlignment.RIGHT,
            customFontStyle = CustomFontStyle.BOLD,
            customFontFamily = CustomFontFamily.MANGO,
            customTextColor = Color.MAGENTA,
            customBgColor = Color.CYAN,
            isOutlineEnabled = true,
            customOutlineColor = Color.YELLOW,
            customOutlineWidthRatio = 0.42f,
            customLineSpacingMultiplier = 1.32f,
            customLetterSpacing = 0.05f,
            customHyphenWrap = true,
            angle = 9f,
            isVertical = true
        )

        val noColorPreset = block.toStylePreset(id = "p1", name = "No Color", includeColors = false)
        assertNull(noColorPreset.textColor)
        assertNull(noColorPreset.bgColor)
        assertNull(noColorPreset.outlineColor)

        val baseTarget = EditableRenderBlock(
            id = 6,
            originalText = "別",
            translatedText = "KEEP ME",
            bounds = RectF(0f, 0f, 80f, 40f),
            customFontSize = 14f,
            customTextColor = Color.BLACK,
            customBgColor = Color.WHITE,
            customOutlineColor = Color.GREEN,
            angle = -5f
        )

        val appliedNoColor = baseTarget.applyPreset(noColorPreset)
        assertEquals("KEEP ME", appliedNoColor.translatedText)
        assertEquals(14f, appliedNoColor.customFontSize)
        assertEquals(-5f, appliedNoColor.angle, 0.001f)
        assertEquals(CustomFontFamily.MANGO, appliedNoColor.customFontFamily)
        assertEquals(CustomFontStyle.BOLD, appliedNoColor.customFontStyle)
        assertEquals(TextAlignment.RIGHT, appliedNoColor.customAlignment)
        assertEquals(0.42f, appliedNoColor.customOutlineWidthRatio!!, 0.001f)
        assertEquals(1.32f, appliedNoColor.customLineSpacingMultiplier!!, 0.001f)
        assertEquals(0.05f, appliedNoColor.customLetterSpacing!!, 0.001f)
        assertEquals(true, appliedNoColor.customHyphenWrap)
        // Target colors kept because includeColors == false
        assertEquals(Color.BLACK, appliedNoColor.customTextColor)
        assertEquals(Color.WHITE, appliedNoColor.customBgColor)
        assertEquals(Color.GREEN, appliedNoColor.customOutlineColor)

        val withColorPreset = block.toStylePreset(id = "p2", name = "With Color", includeColors = true)
        val appliedWithColor = baseTarget.applyPreset(withColorPreset)
        assertEquals(Color.MAGENTA, appliedWithColor.customTextColor)
        assertEquals(Color.CYAN, appliedWithColor.customBgColor)
        assertEquals(Color.YELLOW, appliedWithColor.customOutlineColor)
    }

    @Test
    fun effectiveTypography_fallsBackToDefaultRenderConfigWhenBlockFieldsAreNull() {
        val globalDefaults = RenderConfig(
            disableFontBorder = true,
            defaultOutlineWidthRatio = TextBlock.outlineWidthRatioFromScale(1.75f),
            defaultLineSpacingMultiplier = 1.44f,
            defaultLetterSpacing = 0.09f,
            defaultHyphenWrap = true
        )
        val uncustomized = EditableRenderBlock(
            id = 9,
            originalText = "test",
            translatedText = "test",
            bounds = RectF(0f, 0f, 120f, 60f),
            customFontFamily = CustomFontFamily.SYSTEM_DEFAULT
        )
        assertEquals(1.75f, uncustomized.effectiveOutlineScale(globalDefaults), 0.01f)
        assertEquals(1.44f, uncustomized.effectiveLineSpacingMultiplier(globalDefaults), 0.001f)
        assertEquals(0.09f, uncustomized.effectiveLetterSpacing(globalDefaults), 0.001f)
        assertTrue(uncustomized.isHyphenWrapEffective(globalDefaults))

        val overridden = uncustomized.copy(
            customOutlineWidthRatio = TextBlock.outlineWidthRatioFromScale(0.50f),
            customLineSpacingMultiplier = 1.05f,
            customLetterSpacing = -0.02f,
            customHyphenWrap = false
        )
        assertEquals(0.50f, overridden.effectiveOutlineScale(globalDefaults), 0.01f)
        assertEquals(1.05f, overridden.effectiveLineSpacingMultiplier(globalDefaults), 0.001f)
        assertEquals(-0.02f, overridden.effectiveLetterSpacing(globalDefaults), 0.001f)
        assertFalse(overridden.isHyphenWrapEffective(globalDefaults))
    }

    @Test
    fun forPaintMode_enablesAllStyleAttributesIncludingColorsAndPreservesTextGeometry() {
        val opts = StyleApplyOptions.forPaintMode()
        assertTrue(opts.outlineSize)
        assertTrue(opts.outlineEnabled)
        assertTrue(opts.lineSpacing)
        assertTrue(opts.letterSpacing)
        assertTrue(opts.hyphenWrap)
        assertTrue(opts.fontAndStyle)
        assertTrue(opts.alignment)
        assertTrue(opts.colors)
        assertTrue(opts.jitter)
        assertTrue(opts.flowMode)

        val source = EditableRenderBlock(
            id = 1,
            originalText = "元",
            translatedText = "SRC",
            bounds = RectF(0f, 0f, 100f, 50f),
            customFontSize = 30f,
            customAlignment = TextAlignment.LEFT,
            customFontStyle = CustomFontStyle.BOLD,
            customFontFamily = CustomFontFamily.MANGO,
            customTextColor = Color.RED,
            customBgColor = Color.YELLOW,
            isOutlineEnabled = false,
            customOutlineColor = Color.BLUE,
            customOutlineWidthRatio = 0.48f,
            customLineSpacingMultiplier = 1.35f,
            customLetterSpacing = 0.07f,
            customHyphenWrap = true,
            customJitterAmount = 0.55f,
            customJitterSeed = 12345,
            customFlowMode = TextFlowMode.CASCADE,
            isVertical = false,
            angle = 10f
        )
        val target = EditableRenderBlock(
            id = 2,
            originalText = "先",
            translatedText = "KEEP",
            bounds = RectF(20f, 30f, 180f, 120f),
            customFontSize = 18f,
            customTextColor = Color.BLACK,
            customBgColor = Color.WHITE,
            isOutlineEnabled = true,
            customJitterSeed = 999,
            isVertical = true,
            angle = -8f
        )

        val painted = target.applyStyleFrom(source, opts)
        assertEquals("KEEP", painted.translatedText)
        assertEquals("先", painted.originalText)
        assertEquals(18f, painted.customFontSize)
        assertEquals(20f, painted.bounds.left, 0.001f)
        assertEquals(30f, painted.bounds.top, 0.001f)
        assertEquals(180f, painted.bounds.right, 0.001f)
        assertEquals(120f, painted.bounds.bottom, 0.001f)
        assertEquals(-8f, painted.angle, 0.001f)
        assertTrue(painted.isVertical)

        assertEquals(CustomFontFamily.MANGO, painted.customFontFamily)
        assertEquals(CustomFontStyle.BOLD, painted.customFontStyle)
        assertEquals(TextAlignment.LEFT, painted.customAlignment)
        assertEquals(Color.RED, painted.customTextColor)
        assertEquals(Color.YELLOW, painted.customBgColor)
        assertEquals(Color.BLUE, painted.customOutlineColor)
        assertFalse(painted.isOutlineEnabled)
        assertEquals(0.48f, painted.customOutlineWidthRatio!!, 0.001f)
        assertEquals(1.35f, painted.customLineSpacingMultiplier!!, 0.001f)
        assertEquals(0.07f, painted.customLetterSpacing!!, 0.001f)
        assertEquals(true, painted.customHyphenWrap)
        assertEquals(0.55f, painted.customJitterAmount!!, 0.001f)
        assertEquals(TextFlowMode.CASCADE, painted.customFlowMode)
        assertEquals(999, painted.customJitterSeed)
        // Re-applying to an already painted block is a no-op
        assertEquals(painted, painted.applyStyleFrom(source, opts))
    }

    @Test
    fun stylePresetHelpers_replaceInPlaceDetectModifiedBuiltInsAndRestoreSafely() {
        val defaults = TypesetStylePreset.builtInDefaults()
        assertFalse(TypesetStylePreset.hasModifiedOrMissingBuiltIn(defaults))
        assertNull(TypesetStylePreset.builtInDefaultFor("custom_xyz"))

        val custom = TypesetStylePreset(
            id = "custom_sfx",
            name = "Custom SFX",
            fontFamily = CustomFontFamily.MANGO.name,
            fontStyle = CustomFontStyle.BOLD.name
        )
        val withCustom = defaults + custom
        assertFalse(TypesetStylePreset.hasModifiedOrMissingBuiltIn(withCustom))

        val editedDialogue = defaults.first { it.id == "builtin_dialogue" }.copy(
            name = "Dialogue Wide",
            lineSpacingMultiplier = 1.40f
        )
        val modifiedList = TypesetStylePreset.replacePreset(withCustom, editedDialogue)
        assertEquals("builtin_dialogue", modifiedList.first().id)
        assertEquals("Dialogue Wide", modifiedList.first().name)
        assertEquals(1.40f, modifiedList.first().lineSpacingMultiplier!!, 0.001f)
        assertTrue(TypesetStylePreset.hasModifiedOrMissingBuiltIn(modifiedList))

        val missingOne = modifiedList.filterNot { it.id == "builtin_whisper" }
        assertTrue(TypesetStylePreset.hasModifiedOrMissingBuiltIn(missingOne))

        val restored = TypesetStylePreset.restoreBuiltInDefaults(missingOne)
        assertEquals(defaults + custom, restored)
        assertFalse(TypesetStylePreset.hasModifiedOrMissingBuiltIn(restored))
    }

    @Test
    fun hasVisualChanges_comparesScalarFieldsIgnoringRectAndArrayInstances() {
        val base = listOf(
            EditableRenderBlock(
                id = 1,
                originalText = "あ",
                translatedText = "Hello",
                bounds = RectF(10f, 20f, 110f, 70f),
                fgColor = intArrayOf(0, 0, 0),
                bgColor = intArrayOf(255, 255, 255)
            )
        )
        // Fresh RectF/IntArray instances with identical coordinates/values -> NOT dirty
        val cloned = listOf(
            base.single().copy(
                bounds = RectF(10f, 20f, 110f, 70f),
                fgColor = intArrayOf(0, 0, 0),
                bgColor = intArrayOf(255, 255, 255)
            )
        )
        assertFalse(EditableRenderBlock.hasVisualChanges(cloned, base))

        assertTrue(EditableRenderBlock.hasVisualChanges(emptyList(), base))
        assertTrue(
            EditableRenderBlock.hasVisualChanges(
                listOf(base.single().copy(translatedText = "Hi")),
                base
            )
        )
        assertTrue(
            EditableRenderBlock.hasVisualChanges(
                listOf(base.single().copy(bounds = RectF(12f, 20f, 110f, 70f))),
                base
            )
        )
        assertTrue(
            EditableRenderBlock.hasVisualChanges(
                listOf(base.single().copy(customOutlineWidthRatio = 0.40f)),
                base
            )
        )
        assertTrue(
            EditableRenderBlock.hasVisualChanges(
                listOf(base.single().copy(angle = 5f)),
                base
            )
        )
    }

    @Test
    fun resolveRenderEditorBackOutcome_prioritizesBusyAndSubModesBeforeDiscardConfirm() {
        assertEquals(
            RenderEditorBackOutcome.IGNORE_BUSY,
            resolveRenderEditorBackOutcome(
                isApplyingInpaint = true,
                isInpaintMode = true,
                isPaintStyleActive = true,
                isEyedropperActive = true,
                hasUnsavedChanges = true
            )
        )
        assertEquals(
            RenderEditorBackOutcome.EXIT_INPAINT_MODE,
            resolveRenderEditorBackOutcome(
                isApplyingInpaint = false,
                isInpaintMode = true,
                isPaintStyleActive = true,
                isEyedropperActive = true,
                hasUnsavedChanges = true
            )
        )
        assertEquals(
            RenderEditorBackOutcome.EXIT_PAINT_STYLE_MODE,
            resolveRenderEditorBackOutcome(
                isApplyingInpaint = false,
                isInpaintMode = false,
                isPaintStyleActive = true,
                isEyedropperActive = true,
                hasUnsavedChanges = true
            )
        )
        assertEquals(
            RenderEditorBackOutcome.EXIT_EYEDROPPER_MODE,
            resolveRenderEditorBackOutcome(
                isApplyingInpaint = false,
                isInpaintMode = false,
                isPaintStyleActive = false,
                isEyedropperActive = true,
                hasUnsavedChanges = true
            )
        )
        assertEquals(
            RenderEditorBackOutcome.CONFIRM_DISCARD,
            resolveRenderEditorBackOutcome(
                isApplyingInpaint = false,
                isInpaintMode = false,
                isPaintStyleActive = false,
                isEyedropperActive = false,
                hasUnsavedChanges = true
            )
        )
        assertEquals(
            RenderEditorBackOutcome.DISMISS_CLEAN,
            resolveRenderEditorBackOutcome(
                isApplyingInpaint = false,
                isInpaintMode = false,
                isPaintStyleActive = false,
                isEyedropperActive = false,
                hasUnsavedChanges = false
            )
        )
    }

    @Test
    fun sfxJitterFlowAndRotation_roundTripDtoPresetAndDirtyCheck() {
        val base = EditableRenderBlock(
            id = 10,
            originalText = "ビクッ",
            translatedText = "SPOOOGE",
            bounds = RectF(10f, 10f, 90f, 310f)
        )
        assertEquals(0f, base.effectiveJitterAmount(), 0.001f)
        assertEquals(TextFlowMode.NORMAL, base.effectiveFlowMode())
        assertEquals(
            TextBlock.computeAutoJitterSeed("ビクッ", "SPOOOGE"),
            base.effectiveJitterSeed()
        )

        val rerolled = base.rerollJitterSeed()
        assertNotEquals(base.effectiveJitterSeed(), rerolled.effectiveJitterSeed())

        val styled = rerolled
            .copy(customJitterAmount = 0.65f, customFlowMode = TextFlowMode.CASCADE)
            .rotatedBy(195f)
        assertEquals(-165f, styled.angle, 0.01f)
        assertTrue(EditableRenderBlock.hasVisualChanges(listOf(styled), listOf(base)))
        assertTrue(EditableRenderBlock.hasVisualChanges(listOf(base.copy(customFlowMode = TextFlowMode.WAVE)), listOf(base)))
        assertTrue(EditableRenderBlock.hasVisualChanges(listOf(base.copy(customJitterAmount = 0.25f)), listOf(base)))
        assertTrue(EditableRenderBlock.hasVisualChanges(listOf(rerolled), listOf(base)))

        val domain = styled.toTextBlock()
        assertEquals(0.65f, domain.customJitterAmount!!, 0.001f)
        assertEquals(styled.customJitterSeed, domain.customJitterSeed)
        assertEquals(TextFlowMode.CASCADE, domain.customFlowMode)

        val encoded = Json.encodeToString(TextBlockDto.fromDomain(domain))
        val decoded = Json.decodeFromString<TextBlockDto>(encoded).toDomain()
        val rehydrated = EditableRenderBlock.fromTextBlock(10, decoded)
        assertEquals(0.65f, rehydrated.customJitterAmount!!, 0.001f)
        assertEquals(styled.customJitterSeed, rehydrated.customJitterSeed)
        assertEquals(TextFlowMode.CASCADE, rehydrated.customFlowMode)

        val preset = styled.toStylePreset(id = "custom_cascade", name = "Cascade", includeColors = false)
        assertEquals(0.65f, preset.jitterAmount!!, 0.001f)
        assertEquals(TextFlowMode.CASCADE, preset.resolvedFlowMode())
        val appliedToOther = base.applyPreset(preset)
        assertEquals(0.65f, appliedToOther.customJitterAmount!!, 0.001f)
        assertEquals(TextFlowMode.CASCADE, appliedToOther.customFlowMode)
    }

    @Test
    fun createManualBlock_defaultsToTransparentBackgroundAndRoundTripsThroughDto() {
        val manual = EditableRenderBlock.createManualBlock(
            id = 14,
            bounds = RectF(20f, 30f, 180f, 110f)
        ).copy(translatedText = "Transparent box")

        assertNull("Manual blocks must default to transparent (null) background", manual.customBgColor)

        val domain = manual.toTextBlock()
        assertNull(domain.customBgColor)

        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(listOf(TextBlockDto.fromDomain(domain)))
        val decoded = json.decodeFromString<List<TextBlockDto>>(encoded).single().toDomain()
        assertNull(decoded.customBgColor)

        val restored = EditableRenderBlock.fromTextBlock(14, decoded)
        assertNull(restored.customBgColor)
    }

    @Test
    fun allocateNextBlockId_avoidsCollisionsAfterResetAndUndo() {
        val existing = listOf(
            EditableRenderBlock(id = 1, originalText = "", translatedText = "A", bounds = RectF(0f, 0f, 50f, 30f)),
            EditableRenderBlock(id = 5, originalText = "", translatedText = "B", bounds = RectF(0f, 0f, 50f, 30f))
        )
        assertEquals(6, EditableRenderBlock.allocateNextBlockId(existing, minNextId = 2))
        assertEquals(10, EditableRenderBlock.allocateNextBlockId(existing, minNextId = 10))
        assertEquals(1, EditableRenderBlock.allocateNextBlockId(emptyList(), minNextId = 1))
    }

    @Test
    fun duplicateForPaste_clonesAllStyleTextAndAngleWithFreshIdAndClearedLines() {
        val sourceQuad = Quadrilateral.fromBlockBounds(100f, 120f, 260f, 200f)
            .copy(bubbleBounds = RectF(80f, 100f, 280f, 220f))
        val source = EditableRenderBlock(
            id = 3,
            originalText = "ドン！",
            translatedText = "KABOOM!",
            bounds = RectF(100f, 120f, 260f, 200f),
            customFontSize = 34f,
            customAlignment = TextAlignment.RIGHT,
            customFontStyle = CustomFontStyle.BOLD_ITALIC,
            customFontFamily = CustomFontFamily.MANGO,
            customImportedFontId = null,
            customTextColor = Color.YELLOW,
            customBgColor = Color.RED,
            isOutlineEnabled = true,
            customOutlineColor = Color.BLACK,
            customOutlineWidthRatio = 0.42f,
            customLineSpacingMultiplier = 1.35f,
            customLetterSpacing = 0.08f,
            customHyphenWrap = true,
            customJitterAmount = 0.50f,
            customJitterSeed = 777,
            customFlowMode = TextFlowMode.ARCH,
            isVertical = false,
            language = Language.ENG,
            fgColor = intArrayOf(10, 20, 30),
            bgColor = intArrayOf(240, 240, 240),
            lines = listOf(sourceQuad),
            angle = 22f
        )

        val pasted = source.duplicateForPaste(newId = 9, boundW = 1000f, boundH = 1400f, pasteStepIndex = 1)

        assertEquals(9, pasted.id)
        assertEquals("", pasted.originalText)
        assertEquals("KABOOM!", pasted.translatedText)
        assertTrue("Pasted block must drop source OCR lines so toTextBlock generates fresh quad", pasted.lines.isEmpty())
        assertEquals(160f, pasted.bounds.width(), 0.01f)
        assertEquals(80f, pasted.bounds.height(), 0.01f)
        assertTrue(pasted.bounds.left > source.bounds.left)
        assertTrue(pasted.bounds.top > source.bounds.top)
        assertEquals(34f, pasted.customFontSize)
        assertEquals(TextAlignment.RIGHT, pasted.customAlignment)
        assertEquals(CustomFontStyle.BOLD_ITALIC, pasted.customFontStyle)
        assertEquals(CustomFontFamily.MANGO, pasted.customFontFamily)
        assertEquals(Color.YELLOW, pasted.customTextColor)
        assertEquals(Color.RED, pasted.customBgColor)
        assertEquals(Color.BLACK, pasted.customOutlineColor)
        assertEquals(0.42f, pasted.customOutlineWidthRatio!!, 0.001f)
        assertEquals(1.35f, pasted.customLineSpacingMultiplier!!, 0.001f)
        assertEquals(0.08f, pasted.customLetterSpacing!!, 0.001f)
        assertEquals(true, pasted.customHyphenWrap)
        assertEquals(0.50f, pasted.customJitterAmount!!, 0.001f)
        assertEquals(777, pasted.customJitterSeed)
        assertEquals(TextFlowMode.ARCH, pasted.customFlowMode)
        assertEquals(22f, pasted.angle, 0.01f)

        // Deep-copy guard: mutating source arrays must not mutate pasted arrays
        source.fgColor[0] = 255
        assertEquals(10, pasted.fgColor[0])

        val domain = pasted.toTextBlock()
        assertNull(domain.bubbleBounds)
        assertEquals(22f, domain.angle, 0.01f)
    }

    @Test
    fun duplicateForPaste_cascadesOffsetFlipsAtBottomRightEdgeAndClampsToSmallerCrossPageImage() {
        val cornerBlock = EditableRenderBlock(
            id = 1,
            originalText = "",
            translatedText = "EDGE",
            bounds = RectF(650f, 880f, 800f, 1000f)
        )
        val flipped = cornerBlock.duplicateForPaste(newId = 2, boundW = 800f, boundH = 1000f, pasteStepIndex = 1)
        assertTrue("Must shift left when pinned to right edge", flipped.bounds.left < cornerBlock.bounds.left)
        assertTrue("Must shift up when pinned to bottom edge", flipped.bounds.top < cornerBlock.bounds.top)
        assertTrue(flipped.bounds.left >= 0f && flipped.bounds.right <= 800f)
        assertTrue(flipped.bounds.top >= 0f && flipped.bounds.bottom <= 1000f)

        // Cross-page paste onto smaller 300x200 image with oversized source box 500x300
        val hugeSource = EditableRenderBlock(
            id = 3,
            originalText = "",
            translatedText = "HUGE",
            bounds = RectF(400f, 400f, 900f, 700f)
        )
        val clamped = hugeSource.duplicateForPaste(newId = 4, boundW = 300f, boundH = 200f, pasteStepIndex = 1)
        assertEquals(0f, clamped.bounds.left, 0.01f)
        assertEquals(0f, clamped.bounds.top, 0.01f)
        assertEquals(300f, clamped.bounds.right, 0.01f)
        assertEquals(200f, clamped.bounds.bottom, 0.01f)
    }

    @Test
    fun duplicateForPaste_placesAtVisibleViewportCenterWhenSourceIsOffScreenOrForced() {
        val topSource = EditableRenderBlock(
            id = 1,
            originalText = "",
            translatedText = "SFX",
            bounds = RectF(100f, 80f, 260f, 160f)
        )
        val zoomedLowerViewport = RectF(200f, 2000f, 700f, 2800f)
        val pasted = topSource.duplicateForPaste(
            newId = 2,
            boundW = 800f,
            boundH = 4000f,
            pasteStepIndex = 1,
            visibleViewportRect = zoomedLowerViewport
        )
        assertEquals(450f, pasted.center().x, 0.5f)
        assertEquals(2400f, pasted.center().y, 0.5f)
        assertEquals(160f, pasted.bounds.width(), 0.01f)
        assertEquals(80f, pasted.bounds.height(), 0.01f)

        // Same-session visible source uses cascade offset rather than recentering
        val samePageVisible = RectF(0f, 0f, 800f, 1200f)
        val cascaded = topSource.duplicateForPaste(
            newId = 3,
            boundW = 800f,
            boundH = 1200f,
            pasteStepIndex = 1,
            visibleViewportRect = samePageVisible,
            forceCenterInViewport = false
        )
        assertTrue(cascaded.bounds.left > topSource.bounds.left)
        assertTrue(cascaded.bounds.top > topSource.bounds.top)

        // Cross-page paste forces centering in target viewport even if source coords overlap it
        val forcedCenter = topSource.duplicateForPaste(
            newId = 4,
            boundW = 800f,
            boundH = 1200f,
            pasteStepIndex = 1,
            visibleViewportRect = samePageVisible,
            forceCenterInViewport = true
        )
        assertEquals(400f, forcedCenter.center().x, 0.5f)
        assertEquals(600f, forcedCenter.center().y, 0.5f)
    }

    @Test
    fun renderEditorClipboard_persistsAcrossSessionsAndTracksCascadeIndex() {
        RenderEditorClipboard.clear()
        try {
            assertNull(RenderEditorClipboard.copiedBlock.value)
            assertNull(RenderEditorClipboard.takeNextPasteSpec("page1"))

            val src = EditableRenderBlock(
                id = 1,
                originalText = "元",
                translatedText = "HI",
                bounds = RectF(10f, 20f, 110f, 70f),
                fgColor = intArrayOf(5, 6, 7)
            )
            RenderEditorClipboard.copy(src, sourceSessionKey = "page1")
            src.fgColor[0] = 99
            assertEquals("HI", RenderEditorClipboard.copiedBlock.value?.translatedText)
            assertEquals(5, RenderEditorClipboard.copiedBlock.value?.fgColor?.get(0))

            val p1 = RenderEditorClipboard.takeNextPasteSpec("page1")!!
            val p2 = RenderEditorClipboard.takeNextPasteSpec("page1")!!
            assertTrue(p1.isSameSession)
            assertEquals(1, p1.pasteStepIndex)
            assertEquals(2, p2.pasteStepIndex)

            val crossPage = RenderEditorClipboard.takeNextPasteSpec("page2")!!
            assertFalse(crossPage.isSameSession)
            assertEquals(1, crossPage.pasteStepIndex)
        } finally {
            RenderEditorClipboard.clear()
        }
    }
}
