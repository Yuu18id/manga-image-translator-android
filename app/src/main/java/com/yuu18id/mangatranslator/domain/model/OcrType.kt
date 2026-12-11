package com.yuu18id.mangatranslator.domain.model

import androidx.annotation.StringRes
import com.yuu18id.mangatranslator.R

enum class OcrType(@StringRes val titleResId: Int, val displayName: String) {
    HAYAI_OCR(R.string.ocr_engine_hayai_ocr, "Hayai OCR v2.7 (INT8)")
}
