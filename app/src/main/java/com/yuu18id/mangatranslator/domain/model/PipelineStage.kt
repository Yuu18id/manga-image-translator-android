package com.yuu18id.mangatranslator.domain.model

enum class PipelineStage {
    DETECTION,
    OCR,
    TEXTLINE_MERGE,
    TRANSLATION,
    MASK_REFINEMENT,
    INPAINTING,
    RENDERING
}
