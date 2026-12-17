package com.yuu18id.mangatranslator.data.mask

import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencv.core.Rect as CvRect
import org.opencv.core.Rect

class ComicTextMaskSegmenterTest {

    @Test
    fun computeContextCropWindow_addsBoundedContextAndStaysWithinImageBounds() {
        val box = RectF(100f, 120f, 220f, 200f)
        val roi = Rect(90, 110, 140, 100)

        val window = ComicTextMaskSegmenter.computeContextCropWindow(
            boxBounds = box,
            roiRect = roi,
            imageWidth = 800,
            imageHeight = 1200
        )

        assertTrue(window.left <= 84)
        assertTrue(window.top <= 104)
        assertTrue(window.right >= 236)
        assertTrue(window.bottom >= 216)
        assertTrue(window.left >= 0 && window.top >= 0)
        assertTrue(window.right <= 800 && window.bottom <= 1200)

        // Clamped near top-left image corner
        val cornerBox = RectF(2f, 3f, 60f, 50f)
        val cornerRoi = Rect(0, 0, 70, 60)
        val cornerWindow = ComicTextMaskSegmenter.computeContextCropWindow(
            boxBounds = cornerBox,
            roiRect = cornerRoi,
            imageWidth = 500,
            imageHeight = 500
        )
        assertEquals(0, cornerWindow.left)
        assertEquals(0, cornerWindow.top)
        assertTrue(cornerWindow.right >= 70)
        assertTrue(cornerWindow.bottom >= 60)
    }

    @Test
    fun computeTopLeftLetterbox_preservesAspectRatioInto384Square() {
        val landscape = ComicTextMaskSegmenter.computeTopLeftLetterbox(200, 100)
        assertEquals(384, landscape.scaledWidth)
        assertEquals(192, landscape.scaledHeight)

        val portrait = ComicTextMaskSegmenter.computeTopLeftLetterbox(100, 200)
        assertEquals(192, portrait.scaledWidth)
        assertEquals(384, portrait.scaledHeight)

        val largeCrop = ComicTextMaskSegmenter.computeTopLeftLetterbox(768, 384)
        assertEquals(384, largeCrop.scaledWidth)
        assertEquals(192, largeCrop.scaledHeight)
    }

    @Test
    fun extractTopLeftProbPatch_and_binarizeProbPatch_respectRowStrideAndThresholds() {
        val targetSize = 8
        val full = FloatArray(targetSize * targetSize) { 0.1f }
        // Place valid foreground pixels inside 4x3 top-left patch
        full[0 * targetSize + 1] = 0.85f
        full[2 * targetSize + 3] = 0.42f
        // Place high prob outside valid patch (padded area) -> must be ignored
        full[1 * targetSize + 6] = 0.99f
        full[5 * targetSize + 2] = 0.99f

        val patch = ComicTextMaskSegmenter.extractTopLeftProbPatch(
            fullProbMap = full,
            scaledWidth = 4,
            scaledHeight = 3,
            targetSize = targetSize
        )
        assertEquals(12, patch.size)

        val hardMask = ComicTextMaskSegmenter.binarizeProbPatch(patch, ComicTextMaskSegmenter.DEFAULT_PROB_THRESHOLD)
        assertEquals(1, ComicTextMaskSegmenter.countNonZeroBytes(hardMask))

        val softMask = ComicTextMaskSegmenter.binarizeProbPatch(patch, ComicTextMaskSegmenter.SOFT_FALLBACK_PROB_THRESHOLD)
        assertEquals(2, ComicTextMaskSegmenter.countNonZeroBytes(softMask))
    }

    @Test
    fun canReuseCachedMaskForRoi_validatesPaddedContainment() {
        val box = RectF(50f, 60f, 150f, 200f)
        assertTrue(
            ComicTextMaskSegmenter.canReuseCachedMaskForRoi(
                cachedCropRect = CvRect(40, 50, 130, 170),
                boxBounds = box,
                imageWidth = 400,
                imageHeight = 400
            )
        )
        assertTrue(
            ComicTextMaskSegmenter.canReuseCachedMaskForRoi(
                cachedCropRect = CvRect(48, 58, 104, 144),
                boxBounds = box,
                imageWidth = 400,
                imageHeight = 400
            )
        )
        assertFalse(
            ComicTextMaskSegmenter.canReuseCachedMaskForRoi(
                cachedCropRect = CvRect(50, 58, 104, 144),
                boxBounds = box,
                imageWidth = 400,
                imageHeight = 400
            )
        )
        assertFalse(
            ComicTextMaskSegmenter.canReuseCachedMaskForRoi(
                cachedCropRect = CvRect(0, 0, 0, 100),
                boxBounds = box,
                imageWidth = 400,
                imageHeight = 400
            )
        )
    }
}
