package com.yuu18id.mangatranslator.data.mask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskRefinementTest {

    @Test
    fun computeAdaptiveKernelSize_scalesWithTextThicknessAndImageResolution() {
        // Standard 1024px image: small dialogue gets tight 3x3 kernel, larger text gets wider kernels
        assertEquals(3, MaskRefinement.computeAdaptiveKernelSize(16f, imageMaxDim = 1024, dilationOffset = 20))
        assertEquals(5, MaskRefinement.computeAdaptiveKernelSize(32f, imageMaxDim = 1024, dilationOffset = 20))
        assertEquals(7, MaskRefinement.computeAdaptiveKernelSize(60f, imageMaxDim = 1024, dilationOffset = 20))
        assertEquals(9, MaskRefinement.computeAdaptiveKernelSize(96f, imageMaxDim = 1024, dilationOffset = 20))

        // High-res 2K scan bumps small text slightly (3 -> 5) so upscaled CTD edges stay clean
        assertEquals(5, MaskRefinement.computeAdaptiveKernelSize(16f, imageMaxDim = 2000, dilationOffset = 20))

        // Explicit small dilationOffset is respected
        assertEquals(5, MaskRefinement.computeAdaptiveKernelSize(96f, imageMaxDim = 1024, dilationOffset = 5))
    }

    @Test
    fun shouldPruneBackgroundHalo_onlyActivatesOnUniformHighContrastBackgrounds() {
        // Clean white bubble with black text: low bgStd, high contrast -> prune blurry CTD halo
        assertTrue(MaskRefinement.shouldPruneBackgroundHalo(bgStd = 4.2, fgMean = 22.0, bgMean = 252.0))
        // Dark bubble with white text -> prune blurry CTD halo
        assertTrue(MaskRefinement.shouldPruneBackgroundHalo(bgStd = 8.0, fgMean = 240.0, bgMean = 12.0))

        // Busy screentone or textured artwork -> disable pruning to protect strokes
        assertFalse(MaskRefinement.shouldPruneBackgroundHalo(bgStd = 42.0, fgMean = 25.0, bgMean = 180.0))
        // Low fg-bg contrast -> disable pruning
        assertFalse(MaskRefinement.shouldPruneBackgroundHalo(bgStd = 5.0, fgMean = 135.0, bgMean = 150.0))
    }

    @Test
    fun isCleanManualStrokeExtraction_acceptsTextLikeRatiosOnUniformPanels() {
        assertTrue(MaskRefinement.isCleanManualStrokeExtraction(bgStd = 6.5, strokeRatio = 0.18))
        assertFalse(MaskRefinement.isCleanManualStrokeExtraction(bgStd = 45.0, strokeRatio = 0.18))
        assertFalse(MaskRefinement.isCleanManualStrokeExtraction(bgStd = 5.0, strokeRatio = 0.005))
        assertFalse(MaskRefinement.isCleanManualStrokeExtraction(bgStd = 5.0, strokeRatio = 0.85))
    }
}
