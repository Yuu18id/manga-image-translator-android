package com.yuu18id.mangatranslator.data.rendering

import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextDirection
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.ui.translate.editor.EditableRenderBlock
import com.yuu18id.mangatranslator.ui.translate.editor.computeEffectiveFontSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasTextRendererFallbackTest {

    private val detector = LanguageDetector()

    private fun verticalQuad(text: String = "テスト"): Quadrilateral {
        return Quadrilateral(
            pts = listOf(
                PointF(100f, 100f),
                PointF(140f, 100f),
                PointF(140f, 300f),
                PointF(100f, 300f)
            ),
            text = text,
            isVertical = true
        )
    }

    @Test
    fun resolveRenderTextAndOrientation_usesJapaneseFontWhenUntranslatedAndLanguageNull() {
        val block = TextBlock(
            lines = listOf(verticalQuad("おはよう")),
            text = "おはよう",
            translatedText = "",
            language = null,
            boundingBox = RectF(100f, 100f, 140f, 300f),
            isVertical = true
        )

        val decision = CanvasTextRenderer.resolveRenderTextAndOrientation(
            block = block,
            configDirection = TextDirection.AUTO,
            languageDetector = detector
        )

        assertEquals("おはよう", decision.rawText)
        assertTrue("Untranslated Japanese vertical block must stay vertical in AUTO mode", decision.isVertical)
        assertEquals(Language.JPN, decision.effectiveLanguage)
    }

    @Test
    fun resolveRenderTextAndOrientation_fixesMislabeledEnglishLanguageOnUntranslatedJapaneseFallback() {
        val block = TextBlock(
            lines = listOf(verticalQuad("助けて")),
            text = "助けて",
            translatedText = "",
            language = Language.ENG,
            boundingBox = RectF(100f, 100f, 140f, 300f),
            isVertical = true
        )

        val decision = CanvasTextRenderer.resolveRenderTextAndOrientation(
            block = block,
            configDirection = TextDirection.AUTO,
            languageDetector = detector
        )

        assertEquals("助けて", decision.rawText)
        assertTrue(decision.isVertical)
        assertEquals(Language.JPN, decision.effectiveLanguage)
    }

    @Test
    fun resolveRenderTextAndOrientation_suppressesGarbageAsciiOnVerticalLinesWhenUntranslated() {
        val block = TextBlock(
            lines = listOf(verticalQuad("iii")),
            text = "iii",
            translatedText = "",
            language = Language.ENG,
            boundingBox = RectF(100f, 100f, 140f, 300f),
            isVertical = true
        )

        val decision = CanvasTextRenderer.resolveRenderTextAndOrientation(
            block = block,
            configDirection = TextDirection.AUTO,
            languageDetector = detector
        )

        assertEquals("", decision.rawText)
        assertFalse(decision.isVertical)
    }

    @Test
    fun clampBubbleBounds_preventsInvertedRectOnNeighborCollisionAndPreservesTightBoxWidth() {
        val raw = RectF(200f, 200f, 260f, 280f) // w=60, h=80 -> halfW=30, halfH=40

        // Colliding neighbors squeeze boundLeft > boundRight
        val collisionSafe = CanvasTextRenderer.clampBubbleBounds(
            raw = raw,
            cx = raw.centerX(),
            cy = raw.centerY(),
            detectedLeft = raw.left,
            detectedRight = raw.right,
            detectedTop = raw.top,
            detectedBottom = raw.bottom,
            boundLeft = 270f,
            boundRight = 190f,
            boundTop = 290f,
            boundBottom = 180f,
            canvasWidth = 800,
            canvasHeight = 1200
        )

        assertTrue("Final left must be strictly less than right", collisionSafe.left < collisionSafe.right)
        assertTrue("Final top must be strictly less than bottom", collisionSafe.top < collisionSafe.bottom)

        // Tight box without extra space must not shrink down to 85% width
        val tightBox = CanvasTextRenderer.clampBubbleBounds(
            raw = raw,
            cx = raw.centerX(),
            cy = raw.centerY(),
            detectedLeft = raw.left,
            detectedRight = raw.right,
            detectedTop = raw.top,
            detectedBottom = raw.bottom,
            boundLeft = 10f,
            boundRight = 790f,
            boundTop = 10f,
            boundBottom = 1190f,
            canvasWidth = 800,
            canvasHeight = 1200
        )

        assertEquals(60f, tightBox.width(), 0.01f)
        assertEquals(80f, tightBox.height(), 0.01f)
    }

    @Test
    fun strokeColorContrastAndMoveByOverflow_areSafeAndReadable() {
        val whiteFill = 0xFFFFFFFF.toInt()
        val yellowFill = 0xFFFFEB3B.toInt()
        val blackFill = 0xFF000000.toInt()

        assertEquals(0xFF000000.toInt(), TextBlock.computeContrastingStrokeColor(whiteFill))
        assertEquals(0xFF000000.toInt(), TextBlock.computeContrastingStrokeColor(yellowFill))
        assertEquals(0xFFFFFFFF.toInt(), TextBlock.computeContrastingStrokeColor(blackFill))

        val hugeBox = EditableRenderBlock(
            id = 1,
            originalText = "test",
            translatedText = "test",
            bounds = RectF(10f, 10f, 610f, 610f)
        )
        // Must not throw IllegalArgumentException when block width/height > canvas bounds
        val moved = hugeBox.moveBy(25f, 25f, boundW = 400f, boundH = 400f)
        assertEquals(0f, moved.bounds.left, 0.01f)
        assertEquals(0f, moved.bounds.top, 0.01f)
    }

    @Test
    fun computeOrientedBounds_extractsLocalBoxDimensionsAndRenderEditorPreservesAngle() {
        val center = PointF(250f, 300f)
        val unrotated = listOf(
            PointF(150f, 270f),
            PointF(350f, 270f),
            PointF(350f, 330f),
            PointF(150f, 330f)
        )
        val rotatedPts = unrotated.map { Quadrilateral.rotatePoint(it, center, 45f) }
        val orientedQuad = Quadrilateral.fromOrientedPoints(rotatedPts, angle = 45f, isVertical = false, text = "BAM!")

        val block = TextBlock(
            lines = listOf(orientedQuad),
            text = "BAM!",
            translatedText = "DUAR!",
            boundingBox = orientedQuad.boundingRect(),
            angle = 45f,
            isVertical = false
        )

        val bounds = CanvasTextRenderer.computeOrientedBounds(block)
        assertEquals(200f, bounds.width(), 0.2f)
        assertEquals(60f, bounds.height(), 0.2f)
        assertEquals(250f, bounds.centerX(), 0.2f)
        assertEquals(300f, bounds.centerY(), 0.2f)

        val renderEditable = EditableRenderBlock.fromTextBlock(1, block.copy(boundingBox = bounds, isManualBounds = true))
        val roundTripped = renderEditable.toTextBlock()
        assertEquals(45f, roundTripped.angle, 0.01f)
        assertEquals(200f, roundTripped.boundingBox.width(), 0.2f)
        assertEquals(60f, roundTripped.boundingBox.height(), 0.2f)
    }

    @Test
    fun canApplyHarmonizedLayout_rejectsOverflowOnTightBubbleAndAcceptsSafeFit() {
        val overflowing = LayoutResult(
            lines = listOf("MENYEBALKAN"),
            fontSize = 22f,
            totalWidth = 110f,
            totalHeight = 26f,
            lineHeights = listOf(26f)
        )
        assertFalse(
            "Harmonization must be rejected when enlarged word overflows tight width",
            CanvasTextRenderer.canApplyHarmonizedLayout(
                harmonized = overflowing,
                targetWidth = 70f,
                targetHeight = 120f,
                disableFontBorder = false
            )
        )

        val comfortable = LayoutResult(
            lines = listOf("OKE", "SIP"),
            fontSize = 18f,
            totalWidth = 45f,
            totalHeight = 42f,
            lineHeights = listOf(21f, 21f)
        )
        assertTrue(
            "Harmonization should apply when bumped font still fits comfortably",
            CanvasTextRenderer.canApplyHarmonizedLayout(
                harmonized = comfortable,
                targetWidth = 70f,
                targetHeight = 120f,
                disableFontBorder = false
            )
        )

        // Borderline bubble where removing stroke allowance unlocks harmonized layout
        val borderline = LayoutResult(
            lines = listOf("FIT"),
            fontSize = 20f,
            totalWidth = 96f,
            totalHeight = 24f,
            lineHeights = listOf(24f)
        )
        assertFalse(
            "With outline enabled, stroke allowance reduces available width so borderline text is rejected",
            CanvasTextRenderer.canApplyHarmonizedLayout(
                harmonized = borderline,
                targetWidth = 100f,
                targetHeight = 80f,
                disableFontBorder = false
            )
        )
        assertTrue(
            "With outline disabled, zero stroke allowance permits borderline harmonized layout",
            CanvasTextRenderer.canApplyHarmonizedLayout(
                harmonized = borderline,
                targetWidth = 100f,
                targetHeight = 80f,
                disableFontBorder = true
            )
        )
    }

    @Test
    fun isOutlineEffective_prefersPerBlockSettingOverGlobalDefault() {
        val base = TextBlock(
            lines = emptyList(),
            text = "hi",
            boundingBox = RectF(0f, 0f, 50f, 30f)
        )
        assertTrue(base.copy(customOutlineEnabled = null).isOutlineEffective(disableFontBorder = false))
        assertFalse(base.copy(customOutlineEnabled = null).isOutlineEffective(disableFontBorder = true))
        assertFalse(base.copy(customOutlineEnabled = false).isOutlineEffective(disableFontBorder = false))
        assertTrue(base.copy(customOutlineEnabled = true).isOutlineEffective(disableFontBorder = true))

        val crimsonOutline = 0xFF880E4F.toInt()
        assertEquals(0xFFFFFFFF.toInt(), base.getEffectiveStrokeColor())
        assertEquals(0xFF000000.toInt(), base.copy(customTextColor = 0xFFFFFFFF.toInt()).getEffectiveStrokeColor())
        assertEquals(crimsonOutline, base.copy(customOutlineColor = crimsonOutline).getEffectiveStrokeColor())
        assertEquals(
            crimsonOutline,
            base.copy(customTextColor = 0xFFFFFFFF.toInt(), customOutlineColor = crimsonOutline).getEffectiveStrokeColor()
        )
    }

    @Test
    fun resolveBubbleSearchEnvelope_usesBubbleBoundsCeilingAndInsetsInterior() {
        val raw = RectF(180f, 150f, 260f, 230f)
        val bubble = RectF(120f, 100f, 320f, 300f)

        val envelope = CanvasTextRenderer.resolveBubbleSearchEnvelope(
            raw = raw,
            cx = raw.centerX(),
            cy = raw.centerY(),
            bubbleBounds = bubble,
            neighborLeft = 6f,
            neighborRight = 800f,
            neighborTop = 4f,
            neighborBottom = 800f,
            baseMaxExpandWidth = 280f,
            baseMaxExpandHeight = 144f
        )

        assertEquals(120f, envelope.boundLeft, 0.01f)
        assertEquals(320f, envelope.boundRight, 0.01f)
        assertEquals(100f, envelope.boundTop, 0.01f)
        assertEquals(300f, envelope.boundBottom, 0.01f)
        assertEquals(134f, envelope.fallbackLeft!!, 0.01f)
        assertEquals(306f, envelope.fallbackRight!!, 0.01f)
        assertEquals(114f, envelope.fallbackTop!!, 0.01f)
        assertEquals(286f, envelope.fallbackBottom!!, 0.01f)
        assertTrue(envelope.maxExpandHeight >= 200f)
    }

    @Test
    fun resolveRenderTextAndOrientation_keepsEnglishTextInsideTallBlockLevelQuad() {
        val tallEnglishBlock = TextBlock(
            lines = listOf(
                Quadrilateral.fromBlockBounds(left = 0f, top = 0f, right = 60f, bottom = 140f)
            ),
            text = "What is going on?!",
            translatedText = "",
            boundingBox = RectF(0f, 0f, 60f, 140f),
            isVertical = true
        )

        val decision = CanvasTextRenderer.resolveRenderTextAndOrientation(
            block = tallEnglishBlock,
            configDirection = TextDirection.AUTO,
            languageDetector = LanguageDetector()
        )
        assertEquals("What is going on?!", decision.rawText)
        assertFalse(decision.isVertical)
    }

    @Test
    fun resolveBubbleSearchEnvelope_handlesNeighborIntrudingPastRawEdgesWithoutEmptyRangeCrash() {
        // Reproduces real-world neighbor overlap: neighborTop (748.9327f) > raw.top (742.1952f)
        val raw = RectF(100f, 742.1952f, 220f, 830f)
        val bubble = RectF(80f, 720f, 240f, 850f)

        val envelope = CanvasTextRenderer.resolveBubbleSearchEnvelope(
            raw = raw,
            cx = raw.centerX(),
            cy = raw.centerY(),
            bubbleBounds = bubble,
            neighborLeft = 108f,
            neighborRight = 212f,
            neighborTop = 748.9327f,
            neighborBottom = 824f,
            baseMaxExpandWidth = 300f,
            baseMaxExpandHeight = 200f
        )

        assertTrue(envelope.boundBottom > envelope.boundTop)
        assertTrue(envelope.boundRight > envelope.boundLeft)
        assertEquals(748.9327f, envelope.fallbackTop!!, 0.001f)
        assertEquals(108f, envelope.fallbackLeft!!, 0.001f)
        assertEquals(212f, envelope.fallbackRight!!, 0.001f)
        assertEquals(824f, envelope.fallbackBottom!!, 0.001f)

        // Verify clampBubbleBounds stays well-formed on overlapping neighbor intrusion as well
        val finalRect = CanvasTextRenderer.clampBubbleBounds(
            raw = raw,
            cx = raw.centerX(),
            cy = raw.centerY(),
            detectedLeft = envelope.fallbackLeft!!,
            detectedRight = envelope.fallbackRight!!,
            detectedTop = envelope.fallbackTop!!,
            detectedBottom = envelope.fallbackBottom!!,
            boundLeft = envelope.boundLeft,
            boundRight = envelope.boundRight,
            boundTop = envelope.boundTop,
            boundBottom = envelope.boundBottom,
            canvasWidth = 800,
            canvasHeight = 1200
        )
        assertTrue(finalRect.right > finalRect.left)
        assertTrue(finalRect.bottom > finalRect.top)
    }

    @Test
    fun isEligibleDialogueForHarmonization_excludesMangoDisplayBlocks() {
        val standardBlock = TextBlock(
            lines = emptyList(),
            text = "Hello world",
            boundingBox = RectF(0f, 0f, 100f, 100f),
            customFontFamily = CustomFontFamily.SYSTEM_DEFAULT
        )
        val mangoBlock = standardBlock.copy(customFontFamily = CustomFontFamily.MANGO)
        val jitterBlock = standardBlock.copy(customJitterAmount = 0.35f)
        val cascadeBlock = standardBlock.copy(customFlowMode = TextFlowMode.CASCADE)

        assertTrue(
            CanvasTextRenderer.isEligibleDialogueForHarmonization(
                block = standardBlock,
                fittedFontSize = 20f,
                renderedText = "Hello world"
            )
        )
        assertFalse(
            CanvasTextRenderer.isEligibleDialogueForHarmonization(
                block = mangoBlock,
                fittedFontSize = 20f,
                renderedText = "Hello world"
            )
        )
        assertFalse(
            CanvasTextRenderer.isEligibleDialogueForHarmonization(
                block = jitterBlock,
                fittedFontSize = 20f,
                renderedText = "Hello world"
            )
        )
        assertFalse(
            CanvasTextRenderer.isEligibleDialogueForHarmonization(
                block = cascadeBlock,
                fittedFontSize = 20f,
                renderedText = "Hello world"
            )
        )
    }

    @Test
    fun computeEffectiveFontSize_scalesMangoHigherThanDialogueCapOnLargeBox() {
        val base = EditableRenderBlock(
            id = 1,
            originalText = "ドン",
            translatedText = "BAM",
            bounds = RectF(0f, 0f, 600f, 150f),
            language = Language.ENG,
            isVertical = false,
            customFontFamily = CustomFontFamily.SYSTEM_DEFAULT
        )
        val dialogueEstimate = computeEffectiveFontSize(base)
        val mangoEstimate = computeEffectiveFontSize(base.copy(customFontFamily = CustomFontFamily.MANGO))

        assertEquals(42f, dialogueEstimate, 0.01f)
        assertTrue("Mango auto estimate should scale past 42pt cap on big SFX box ($mangoEstimate)", mangoEstimate > 90f)

        // Narrow tall Mango box uses area-aware estimate rather than collapsing to 1-line width
        val narrowTallMango = computeEffectiveFontSize(
            base.copy(
                translatedText = "OH MY GOD",
                bounds = RectF(0f, 0f, 80f, 300f),
                customFontFamily = CustomFontFamily.MANGO
            )
        )
        assertTrue("Narrow tall Mango box estimate should stay readable ($narrowTallMango)", narrowTallMango > 30f)
    }

    @Test
    fun drawHelpers_scaleHeartAdvanceAndVerticalCharGapConsistently() {
        assertEquals(20f * 0.90f, MangaTextDrawHelper.computeHeartAdvance(20f, 0f), 0.001f)
        assertTrue(MangaTextDrawHelper.computeHeartAdvance(20f, 0.25f) > 20f * 0.90f)
        assertTrue(MangaTextDrawHelper.computeHeartAdvance(20f, -0.50f) >= 20f * 0.90f * 0.65f - 0.001f)

        assertEquals(0f, MangaTextDrawHelper.computeVerticalExtraCharGap(4f, 20f, 0f), 0.001f)
        assertTrue(MangaTextDrawHelper.computeVerticalExtraCharGap(4f, 20f, 0.15f) > 0f)
        assertTrue(MangaTextDrawHelper.computeVerticalExtraCharGap(4f, 20f, -0.5f) >= -4f * 0.65f - 0.001f)
    }
}
