package com.yuu18id.mangatranslator.domain.usecase

import android.graphics.Bitmap
import android.util.Log
import com.yuu18id.mangatranslator.data.mask.MaskRefinement
import com.yuu18id.mangatranslator.data.ml.Inpainter
import com.yuu18id.mangatranslator.data.ml.OcrEngine
import com.yuu18id.mangatranslator.data.ml.TextDetector
import com.yuu18id.mangatranslator.data.ml.TextRenderer
import com.yuu18id.mangatranslator.data.textline.BracketBalancer
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.ReadingOrderSorter
import com.yuu18id.mangatranslator.data.textline.TextlineMerger
import com.yuu18id.mangatranslator.data.translation.TranslationBlockProcessor
import com.yuu18id.mangatranslator.data.translation.TranslatorFactory
import kotlinx.coroutines.CancellationException
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.PipelineStage
import com.yuu18id.mangatranslator.domain.model.PipelineState
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslationConfig

import com.yuu18id.mangatranslator.domain.model.TranslationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TranslateImageUseCase @Inject constructor(
    private val textDetector: TextDetector,
    private val ocrEngine: OcrEngine,
    private val textlineMerger: TextlineMerger,
    private val readingOrderSorter: ReadingOrderSorter,
    private val bracketBalancer: BracketBalancer,
    private val translationBlockProcessor: TranslationBlockProcessor,
    private val translatorFactory: TranslatorFactory,
    private val maskRefinement: MaskRefinement,
    private val inpainter: Inpainter,
    private val textRenderer: TextRenderer
) {
    companion object {
        private const val TAG = "MangaTranslator"
        private val RTL_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT)
        private val languageDetector = LanguageDetector()

        internal fun resolveReadingOrderRtl(sourceLang: Language?, blocks: List<TextBlock>): Boolean {
            if (sourceLang != null) {
                return sourceLang in RTL_LANGUAGES
            }
            val combinedText = blocks.joinToString(" ") { it.text }.trim()
            if (combinedText.isNotEmpty()) {
                when (languageDetector.detectScript(combinedText)) {
                    Language.JPN, Language.CHS, Language.CHT -> return true
                    Language.KOR, Language.ENG, Language.IND, Language.THA, Language.VIE -> return false
                    else -> Unit
                }
            }
            if (blocks.any { it.isVertical }) {
                return true
            }
            return true
        }
    }

    suspend fun detectOnly(image: Bitmap, config: com.yuu18id.mangatranslator.domain.model.DetectorConfig): TextDetector.DetectionResult {
        return textDetector.detect(image, config)
    }

    operator fun invoke(image: Bitmap, config: TranslationConfig): Flow<PipelineState> = flow {
        var currentStage = PipelineStage.DETECTION
        val startTime = System.currentTimeMillis()

        Log.i(TAG, "==================================================")
        Log.i(TAG, "▶ START TRANSLATION PIPELINE (Direct Auto Mode)")
        Log.i(TAG, "Image Size: ${image.width}x${image.height}")
        Log.i(TAG, "Translator: ${config.translator.translatorType}, Target: ${config.translator.targetLang}, Source: ${config.translator.sourceLang ?: "AUTO"}")
        Log.i(TAG, "==================================================")

        try {
            currentStage = PipelineStage.DETECTION
            emit(PipelineState.Progress(currentStage, 0.1f, "Detecting text bubbles..."))
            val detStart = System.currentTimeMillis()
            val detections = textDetector.detect(image, config.detector)
            Log.i(TAG, "✓ [1/7 DETECTION] Found ${detections.textlines.size} textlines in ${System.currentTimeMillis() - detStart}ms")

            if (detections.textlines.isEmpty()) {
                Log.w(TAG, "⚠ No textlines detected in image. Skipping remaining stages.")
                emit(PipelineState.Completed(createEmptyResult(image, config, startTime)))
                return@flow
            }

            executePipelineInternal(image, detections.textlines, detections.mask, config, startTime).collect {
                emit(it)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val (errorMessage, causeException) = formatPipelineError(t)
            Log.e(TAG, "❌ PIPELINE ERROR at stage $currentStage: $errorMessage", t)
            emit(PipelineState.Error(currentStage, errorMessage, causeException))
        }
    }.flowOn(Dispatchers.Default)

    fun executeFromDetections(
        image: Bitmap,
        customTextlines: List<Quadrilateral>,
        config: TranslationConfig,
        rawMask: Bitmap? = null
    ): Flow<PipelineState> = flow {
        val startTime = System.currentTimeMillis()
        Log.i(TAG, "==================================================")
        Log.i(TAG, "▶ START TRANSLATION PIPELINE (From Curated Boxes: ${customTextlines.size} items)")
        Log.i(TAG, "==================================================")

        if (customTextlines.isEmpty()) {
            emit(PipelineState.Completed(createEmptyResult(image, config, startTime)))
            return@flow
        }

        try {
            executePipelineInternal(image, customTextlines, rawMask, config, startTime).collect {
                emit(it)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val (errorMessage, causeException) = formatPipelineError(t)
            Log.e(TAG, "❌ PIPELINE ERROR from custom detections: $errorMessage", t)
            emit(PipelineState.Error(PipelineStage.OCR, errorMessage, causeException))
        }
    }.flowOn(Dispatchers.Default)

    private fun executePipelineInternal(
        image: Bitmap,
        textlines: List<Quadrilateral>,
        rawMask: Bitmap?,
        config: TranslationConfig,
        startTime: Long
    ): Flow<PipelineState> = flow {
        coroutineScope {
            // Cluster textlines into speech bubbles before block-level Hayai OCR.
            // Whole-block detectors (ogkalu) already output grouped text blocks, so bypass line-merging.
            var currentStage = PipelineStage.TEXTLINE_MERGE
            emit(PipelineState.Progress(currentStage, 0.25f, "Clustering text bubbles..."))
            val isBlockDetector = config.detector.detectorType == com.yuu18id.mangatranslator.domain.model.DetectorType.OGKALU ||
                textlines.all { it.isBlockLevel }
            val initialBlocks = if (isBlockDetector) {
                textlineMerger.wrapAsIndividualBlocks(textlines)
            } else {
                textlineMerger.merge(textlines)
            }
            Log.i(
                TAG,
                if (isBlockDetector) {
                    "✓ [PRE-OCR BYPASS] Preserved ${initialBlocks.size} block-level detections from ${config.detector.detectorType}"
                } else {
                    "✓ [PRE-OCR MERGE] Clustered ${textlines.size} textlines into ${initialBlocks.size} speech bubbles"
                }
            )

            // Recognize whole bubbles directly with Hayai OCR v2.7 (INT8)
            currentStage = PipelineStage.OCR
            emit(PipelineState.Progress(currentStage, 0.35f, "Reading speech bubbles (${config.ocr.ocrType.displayName})..."))
            val ocrStart = System.currentTimeMillis()
            var mergedBlocks = ocrEngine.recognizeBlocks(image, initialBlocks, config.ocr)
            Log.i(TAG, "✓ [2/7 OCR] ${config.ocr.ocrType.displayName} recognized ${mergedBlocks.size} speech bubbles in ${System.currentTimeMillis() - ocrStart}ms")

            val isRtl = resolveReadingOrderRtl(config.translator.sourceLang, mergedBlocks)
            mergedBlocks = readingOrderSorter.sort(mergedBlocks, isRtl = isRtl)
            val balancedBlocks = mergedBlocks.map { block ->
                val balancedText = bracketBalancer.balance(block.text)
                block.copy(text = balancedText)
            }
            Log.i(TAG, "✓ [3/7 MERGE] Grouped into ${balancedBlocks.size} text blocks:")
            balancedBlocks.forEachIndexed { i, b ->
                Log.i(TAG, "   Block $i [${b.lines.size} lines]: \"${b.text}\" bounds=${b.mergedBoundingBox()}")
            }

            // 4. Translation & Inpainting concurrently now that Hayai OCR finished
            currentStage = PipelineStage.TRANSLATION
            emit(PipelineState.Progress(currentStage, 0.65f, "Translating text via ${config.translator.translatorType.displayName}..."))
            val activeInpaintingDeferred = async(Dispatchers.Default) {
                performInpainting(image, textlines, rawMask, config.inpainter, isAsync = true)
            }
            val transStart = System.currentTimeMillis()
            val translator = translatorFactory.getTranslator(config.translator.translatorType)
            val translatedBlocks = translationBlockProcessor.translateAndVerify(
                blocks = balancedBlocks,
                translator = translator,
                config = config.translator,
                clearCustomFontSize = false
            )
            Log.i(TAG, "✓ [4/7 TRANSLATION] API finished in ${System.currentTimeMillis() - transStart}ms")

            // Await inpainting completion
            emit(PipelineState.Progress(PipelineStage.INPAINTING, 0.85f, "Finishing inpainting and preparing layout..."))
            val inpaintedImage = activeInpaintingDeferred.await()

            // 7. Rendering
            currentStage = PipelineStage.RENDERING
            emit(PipelineState.Progress(currentStage, 0.95f, "Rendering translated text..."))
            val renderStart = System.currentTimeMillis()
            val (finalImage, updatedBlocks) = textRenderer.renderWithUpdatedBlocks(inpaintedImage, translatedBlocks, config.render)
            Log.i(TAG, "✓ [7/7 RENDERING] Completed in ${System.currentTimeMillis() - renderStart}ms")

            // 8. Completed
            val endTime = System.currentTimeMillis()
            val totalTime = endTime - startTime
            Log.i(TAG, "==================================================")
            Log.i(TAG, "★ TRANSLATION COMPLETED SUCCESSFULLY in ${totalTime}ms (Concurrent Pipeline)")
            Log.i(TAG, "==================================================")

            emit(
                PipelineState.Completed(
                    TranslationResult(
                        originalImage = image,
                        translatedImage = finalImage,
                        textBlocks = updatedBlocks,
                        config = config,
                        timestamp = startTime,
                        processingTimeMs = totalTime,
                        inpaintedImage = inpaintedImage
                    )
                )
            )
        }
    }.flowOn(Dispatchers.Default)

    private fun createEmptyResult(image: Bitmap, config: TranslationConfig, startTime: Long): TranslationResult {
        val endTime = System.currentTimeMillis()
        return TranslationResult(
            originalImage = image,
            translatedImage = image,
            textBlocks = emptyList(),
            config = config,
            timestamp = startTime,
            processingTimeMs = endTime - startTime
        )
    }

    private fun formatPipelineError(t: Throwable): Pair<String, Exception> {
        val errorMessage = if (t is OutOfMemoryError) {
            System.gc()
            "Memori tidak mencukupi untuk memproses gambar (Out of Memory). Coba gunakan gambar dengan resolusi lebih kecil."
        } else {
            t.message ?: "Unknown error"
        }
        val causeException = if (t is Exception) t else Exception(errorMessage, t)
        return errorMessage to causeException
    }

    private suspend fun performInpainting(
        image: Bitmap,
        textlines: List<Quadrilateral>,
        rawMask: Bitmap?,
        config: com.yuu18id.mangatranslator.domain.model.InpaintConfig,
        isAsync: Boolean
    ): Bitmap {
        val mode = if (isAsync) "ASYNC" else "SEQUENTIAL"
        val maskStart = System.currentTimeMillis()
        val refinedMask = maskRefinement.refine(
            rawMask = rawMask,
            textlines = textlines,
            config = config,
            fallbackWidth = image.width,
            fallbackHeight = image.height,
            sourceImage = image
        )
        if (rawMask != null && !rawMask.isRecycled) {
            try { rawMask.recycle() } catch (_: Throwable) {}
        }
        Log.i(TAG, "✓ [$mode MASK REFINEMENT] Completed in ${System.currentTimeMillis() - maskStart}ms")

        val inpaintStart = System.currentTimeMillis()
        val inpainted = inpainter.inpaint(image, refinedMask, config)
        refinedMask.recycle()
        Log.i(TAG, "✓ [$mode INPAINTING] Completed in ${System.currentTimeMillis() - inpaintStart}ms")
        return inpainted
    }
}
