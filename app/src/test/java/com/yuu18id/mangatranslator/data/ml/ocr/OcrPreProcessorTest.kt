package com.yuu18id.mangatranslator.data.ml.ocr

import com.yuu18id.mangatranslator.data.ml.ocr.OcrPreProcessor.BoxF
import com.yuu18id.mangatranslator.data.ml.ocr.OcrPreProcessor.IntBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrPreProcessorTest {

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val darkBg = 0xFF101010.toInt()
    private val lightFg = 0xFFF5F5F5.toInt()

    @Test
    fun buildNeighborCropPlan_preservesFullPaddingForStandaloneBalloon() {
        val target = BoxF(100f, 100f, 300f, 400f)
        val farNeighbor = BoxF(420f, 100f, 600f, 400f)

        val plan = OcrPreProcessor.buildNeighborCropPlan(
            target = target,
            targetLines = listOf(target),
            neighborRegions = listOf(farNeighbor),
            padX = 24,
            padY = 24,
            imageWidth = 800,
            imageHeight = 800
        )

        assertEquals(IntBox(76, 76, 324, 424), plan.cropBox)
        assertFalse(plan.hasNeighborInteractions)
    }

    @Test
    fun buildNeighborCropPlan_clampsSidePaddingToGapMidpointForCloseFusedBalloons() {
        val leftBalloon = BoxF(100f, 120f, 300f, 420f)
        val rightBalloon = BoxF(310f, 120f, 510f, 420f) // 10px seam gap

        val leftPlan = OcrPreProcessor.buildNeighborCropPlan(
            target = leftBalloon,
            targetLines = listOf(leftBalloon),
            neighborRegions = listOf(rightBalloon),
            padX = 24,
            padY = 24,
            imageWidth = 800,
            imageHeight = 800
        )
        // Outer left keeps full +24px pad; facing right clamps cleanly at gap midpoint (305)
        assertEquals(76, leftPlan.cropBox.left)
        assertEquals(305, leftPlan.cropBox.right)
        assertFalse(leftPlan.hasNeighborInteractions)

        val rightPlan = OcrPreProcessor.buildNeighborCropPlan(
            target = rightBalloon,
            targetLines = listOf(rightBalloon),
            neighborRegions = listOf(leftBalloon),
            padX = 24,
            padY = 24,
            imageWidth = 800,
            imageHeight = 800
        )
        // Facing left clamps cleanly at gap midpoint (305); outer right keeps full +24px pad
        assertEquals(305, rightPlan.cropBox.left)
        assertEquals(534, rightPlan.cropBox.right)
        assertFalse(rightPlan.hasNeighborInteractions)
    }

    @Test
    fun applyNeighborMasksAndTrim_cutsSideOverlapAlongWhitespaceValleyBeforeNeighborColumn() {
        // Left box overshoots into Right bubble at x=290..318 (28px overlap):
        // - Left's last column sits at x=270..288
        // - White gutter sits at x=289..304
        // - Right's first column sits inside the overlap at x=305..318
        val leftBalloon = BoxF(100f, 100f, 318f, 360f)
        val rightBalloon = BoxF(290f, 100f, 500f, 360f)

        val fullW = 600
        val fullH = 460
        val pagePixels = IntArray(fullW * fullH) { white }

        fun drawInkColumn(x0: Int, x1: Int, y0: Int, y1: Int) {
            for (y in y0 until y1) {
                for (x in x0 until x1) {
                    pagePixels[y * fullW + x] = black
                }
            }
        }
        drawInkColumn(270, 288, 120, 340) // Left balloon's rightmost ("awal") column
        drawInkColumn(306, 326, 120, 340) // Right balloon's leftmost ("akhir") column

        // 1) Crop Left balloon
        val leftPlan = OcrPreProcessor.buildNeighborCropPlan(
            target = leftBalloon,
            targetLines = listOf(leftBalloon),
            neighborRegions = listOf(rightBalloon),
            padX = 24,
            padY = 24,
            imageWidth = fullW,
            imageHeight = fullH
        )
        assertEquals(318, leftPlan.cropBox.right)
        assertEquals(1, leftPlan.overlapSplits.size)
        assertTrue(leftPlan.overlapSplits.first().trimCropEdge)

        val lBox = leftPlan.cropBox
        val leftCrop = extractSubPixels(pagePixels, fullW, lBox)
        val leftTrimmed = OcrPreProcessor.applyNeighborMasksAndTrim(leftCrop, lBox.width, lBox.height, leftPlan)
        val leftKeptRightWorld = lBox.left + leftTrimmed.right
        // Cut must fall inside white gutter [289..305], preserving Left's column (..288) and excluding Right's (306..)
        assertTrue("Left crop edge ($leftKeptRightWorld) must stay past Left's column (>=289)", leftKeptRightWorld >= 289)
        assertTrue("Left crop edge ($leftKeptRightWorld) must exclude Right's column (<=305)", leftKeptRightWorld <= 305)

        // 2) Crop Right balloon
        val rightPlan = OcrPreProcessor.buildNeighborCropPlan(
            target = rightBalloon,
            targetLines = listOf(rightBalloon),
            neighborRegions = listOf(leftBalloon),
            padX = 24,
            padY = 24,
            imageWidth = fullW,
            imageHeight = fullH
        )
        assertEquals(290, rightPlan.cropBox.left)
        assertEquals(1, rightPlan.overlapSplits.size)
        assertTrue(rightPlan.overlapSplits.first().trimCropEdge)

        val rBox = rightPlan.cropBox
        val rightCrop = extractSubPixels(pagePixels, fullW, rBox)
        val rightTrimmed = OcrPreProcessor.applyNeighborMasksAndTrim(rightCrop, rBox.width, rBox.height, rightPlan)
        val rightKeptLeftWorld = rBox.left + rightTrimmed.left
        assertTrue("Right crop left ($rightKeptLeftWorld) must exclude Left's column (>=289)", rightKeptLeftWorld >= 289)
        assertTrue("Right crop left ($rightKeptLeftWorld) must preserve Right's column (<=305)", rightKeptLeftWorld <= 305)
    }

    @Test
    fun applyNeighborMasksAndTrim_masksDiagonalCornerWithDarkBubbleBackgroundWithoutClippingLowerBody() {
        // Staggered diagonal double-balloon with dark balloon background:
        // Left-lower sits at [100..300, 260..520]; Right-upper touches its top-right corner [280..480, 100..296]
        val leftLower = BoxF(100f, 260f, 300f, 520f)
        val rightUpper = BoxF(280f, 100f, 480f, 296f)

        val fullW = 600
        val fullH = 600
        val pagePixels = IntArray(fullW * fullH) { darkBg }
        // Light glyph inside Right-upper's leaking bottom-left corner
        for (y in 242..290) {
            for (x in 288..318) {
                pagePixels[y * fullW + x] = lightFg
            }
        }
        // Light glyph inside Left-lower's unaffected bottom-right zone
        for (y in 360..480) {
            for (x in 275..295) {
                pagePixels[y * fullW + x] = lightFg
            }
        }

        val plan = OcrPreProcessor.buildNeighborCropPlan(
            target = leftLower,
            targetLines = listOf(leftLower),
            neighborRegions = listOf(rightUpper),
            padX = 24,
            padY = 24,
            imageWidth = fullW,
            imageHeight = fullH
        )

        // Vertical overlap is only 36/260 (< 0.55), so right edge keeps full width for bottom text
        assertEquals(324, plan.cropBox.right)
        assertTrue("Expected static mask for top-right padding corner", plan.staticMasksInCrop.isNotEmpty())
        assertTrue("Expected overlap split for corner intersection", plan.overlapSplits.isNotEmpty())
        assertFalse("Partial corner neighbor must mask locally rather than trimming whole right edge", plan.overlapSplits.first().trimCropEdge)

        val box = plan.cropBox
        val cropPixels = extractSubPixels(pagePixels, fullW, box)
        val trimmed = OcrPreProcessor.applyNeighborMasksAndTrim(cropPixels, box.width, box.height, plan)
        assertEquals(box.width, trimmed.right)

        // Leaking glyph in top-right corner (e.g. world x=310, y=250 -> above target.top=260, inside Right-upper) must be masked to darkBg
        val leakCx = 310 - box.left
        val leakCy = 250 - box.top
        assertEquals(darkBg, cropPixels[leakCy * box.width + leakCx])

        // Lower-right glyph belonging to leftLower (world x=285, y=420) must remain intact
        val safeCx = 285 - box.left
        val safeCy = 420 - box.top
        assertEquals(lightFg, cropPixels[safeCy * box.width + safeCx])
    }

    @Test
    fun buildNeighborCropPlan_skipsEnclosingNeighborAndRespectsMultiLineTargetShape() {
        val target = BoxF(120f, 120f, 300f, 320f)
        val outerNested = BoxF(100f, 100f, 340f, 350f) // encloses 100% of target
        val nestedPlan = OcrPreProcessor.buildNeighborCropPlan(
            target = target,
            targetLines = listOf(target),
            neighborRegions = listOf(outerNested),
            padX = 24,
            padY = 24,
            imageWidth = 500,
            imageHeight = 500
        )
        assertFalse(nestedPlan.hasNeighborInteractions)
        assertEquals(IntBox(96, 96, 324, 344), nestedPlan.cropBox)

        // L-shaped multi-line block where right-upper neighbor sits strictly inside concave notch
        val lineLeft = BoxF(100f, 100f, 160f, 340f)
        val lineRightBottom = BoxF(165f, 220f, 240f, 340f)
        val lShapedMerged = BoxF(100f, 100f, 240f, 340f)
        val notchNeighbor = BoxF(170f, 100f, 260f, 205f)

        val lPlan = OcrPreProcessor.buildNeighborCropPlan(
            target = lShapedMerged,
            targetLines = listOf(lineLeft, lineRightBottom),
            neighborRegions = listOf(notchNeighbor),
            padX = 20,
            padY = 20,
            imageWidth = 500,
            imageHeight = 500
        )
        assertTrue("Concave notch neighbor should become a static mask without creating overlap splits", lPlan.overlapSplits.isEmpty())
        assertEquals(1, lPlan.staticMasksInCrop.size)
    }

    private fun extractSubPixels(full: IntArray, fullW: Int, box: IntBox): IntArray {
        val out = IntArray(box.width * box.height)
        for (dy in 0 until box.height) {
            val srcOff = (box.top + dy) * fullW + box.left
            System.arraycopy(full, srcOff, out, dy * box.width, box.width)
        }
        return out
    }
}
