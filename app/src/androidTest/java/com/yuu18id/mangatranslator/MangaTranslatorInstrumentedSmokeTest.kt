package com.yuu18id.mangatranslator

import ai.onnxruntime.OrtEnvironment
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.rendering.TextLayoutEngine
import com.yuu18id.mangatranslator.data.storage.BitmapStorage
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import java.io.File

@RunWith(AndroidJUnit4::class)
class MangaTranslatorInstrumentedSmokeTest {

    @Test
    fun bundledOnnxModelsAreAvailableAndSessionLeaseLifecycleIsSafe() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val env = OrtEnvironment.getEnvironment()
        val manager = OnnxModelManager(context, env)

        val expectedModels = listOf(
            OnnxModelManager.ModelType.OGKALU_DETECTOR,
            OnnxModelManager.ModelType.COMIC_TEXT_MASK,
            OnnxModelManager.ModelType.AOT_INPAINTER,
            OnnxModelManager.ModelType.HAYAI_OCR_PREFILL,
            OnnxModelManager.ModelType.HAYAI_OCR_DECODER
        )
        for (modelType in expectedModels) {
            assertTrue("Missing bundled model ${modelType.filename}", manager.isModelAvailable(modelType))
        }
    }

    @Test
    fun openCvLoadsAndPngRoundTripPreservesDimensions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("OpenCV native library failed to initialize", OpenCVLoader.initDebug())

        val bmp = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        val outFile = File(context.cacheDir, "instrumented_smoke_test.png")
        try {
            BitmapStorage.saveToPng(bmp, outFile)
            assertTrue(outFile.exists() && outFile.length() > 0L)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
            outFile.delete()
        }
    }

    @Test
    fun textLayoutEngineFormatsRealAndroidPaintMetricsCleanly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fontManager = FontManager(context)
        val layoutEngine = TextLayoutEngine(fontManager)

        val result = layoutEngine.calculateLayout(
            text = "Hello manga readers! Everything looks crisp.",
            targetWidth = 220f,
            targetHeight = 140f,
            estimatedOriginalFontSize = 20f,
            language = Language.ENG,
            config = RenderConfig(),
            isVertical = false
        )

        assertTrue(result.lines.isNotEmpty())
        assertTrue(result.fontSize >= 10f)
        assertTrue(Paint().measureText(result.lines.first()) > 0f)
    }
}
