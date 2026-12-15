package com.yuu18id.mangatranslator.domain.model

import android.graphics.Bitmap

/**
 * Preserves completed OCR source blocks and clean inpainted background when the
 * translation stage fails so retrying skips Detection, OCR, Mask Refinement, and Inpainting.
 */
data class PartialTranslationCheckpoint(
    val sourceBlocks: List<TextBlock>,
    val inpaintedImage: Bitmap
)

sealed class PipelineState {
    data class Progress(
        val stage: PipelineStage, 
        val progress: Float, 
        val message: String = ""
    ) : PipelineState()
    
    data class Completed(
        val result: TranslationResult
    ) : PipelineState()
    
    data class Error(
        val stage: PipelineStage, 
        val message: String, 
        val cause: Throwable? = null,
        val checkpoint: PartialTranslationCheckpoint? = null
    ) : PipelineState()
}
