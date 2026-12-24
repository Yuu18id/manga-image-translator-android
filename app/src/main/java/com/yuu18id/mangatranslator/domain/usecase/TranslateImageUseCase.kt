package com.yuu18id.mangatranslator.domain.usecase

import android.graphics.Bitmap
import android.util.Log
import com.yuu18id.mangatranslator.BuildConfig
import com.yuu18id.mangatranslator.data.mask.MaskRefinement
import com.yuu18id.mangatranslator.data.ml.Inpainter
import com.yuu18id.mangatranslator.data.ml.OcrEngine
import com.yuu18id.mangatranslator.data.ml.TextDetector
import com.yuu18id.mangatranslator.data.ml.TextRenderer
import com.yuu18id.mangatranslator.data.ml.inpainting.AotInpainter
import com.yuu18id.mangatranslator.data.textline.BracketBalancer
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.ReadingOrderSorter
import com.yuu18id.mangatranslator.data.translation.TranslationBlockProcessor
import com.yuu18id.mangatranslator.data.translation.TranslatorFactory
import kotlinx.coroutines.CancellationException
import com.yuu18id.mangatranslator.domain.model.DetectorConfig
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.PartialTranslationCheckpoint
import com.yuu18id.mangatranslator.domain.model.PipelineStage
import com.yuu18id.mangatranslator.domain.model.PipelineState
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TranslateImageUseCase @Inject constructor(
    private val textDetector: TextDetector,
    private val ocrEngine: OcrEngine,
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

        internal data class ConcurrentStageOutcome<T>(
            val translatedBlocks: List<TextBlock>? = null,
            val translationFailure: Throwable? = null,
            val inpainted: T? = null,
            val inpaintingFailure: Throwable? = null
        )

        internal suspend fun <T> runTranslationAndInpaintingConcurrently(
            runTranslation: suspend () -> List<TextBlock>,
            runInpainting: suspend () -> T,
            onTranslationSucceeded: suspend () -> Unit = {}
        ): ConcurrentStageOutcome<T> = supervisorScope {
            val inpaintingDeferred = async(Dispatchers.Default) {
                runInpainting()
            }

            var blocks: List<TextBlock>? = null
            var transErr: Throwable? = null
            try {
                blocks = runTranslation()
            } catch (t: Throwable) {
                if (t is CancellationException) {
                    inpaintingDeferred.cancel(t)
                    throw t
                }
                transErr = t
            }

            if (transErr == null) {
                onTranslationSucceeded()
            }

            var inpainted: T? = null
            var inpaintErr: Throwable? = null
            try {
                inpainted = inpaintingDeferred.await()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                inpaintErr = t
            }

            ConcurrentStageOutcome(
                translatedBlocks = blocks,
                translationFailure = transErr,
                inpainted = inpainted,
                inpaintingFailure = inpaintErr
            )
        }

        internal fun wrapQuadsAsBlocks(textlines: List<Quadrilateral>): List<TextBlock> {
            if (textlines.isEmpty()) return emptyList()
            return textlines.map { quad ->
                TextBlock(
                    lines = listOf(quad),
                    text = quad.text.trim(),
                    translatedText = "",
                    language = null,
                    fgColor = quad.fgColor,
                    bgColor = quad.bgColor,
                    boundingBox = quad.boundingRect(),
                    angle = quad.angle,
                    isVertical = quad.isVertical,
                    bubbleBounds = quad.bubbleBounds
                )
            }
        }

        internal fun resolveAutoSourceConfig(
            config: TranslationConfig,
            blocks: List<TextBlock>
        ): TranslationConfig {
            if (config.translator.sourceLang != null || blocks.isEmpty()) return config
            val detected = languageDetector.detectSourceLanguage(blocks.map { it.text }) ?: return config
            return config.copy(translator = config.translator.copy(sourceLang = detected))
        }

        internal fun resolveReadingOrderRtl(sourceLang: Language?, blocks: List<TextBlock>): Boolean {
            if (sourceLang != null) {
                return sourceLang in RTL_LANGUAGES
            }
            return when (languageDetector.detectSourceLanguage(blocks.map { it.text })) {
                Language.JPN, Language.CHS, Language.CHT -> true
                Language.KOR, Language.ENG, Language.IND, Language.THA, Language.VIE,
                Language.RUS, Language.ELL -> false
                else -> true
            }
        }
    }

    suspend fun detectOnly(image: Bitmap, config: DetectorConfig): TextDetector.DetectionResult {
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

            executePipelineInternal(image, detections.textlines, config, startTime).collect {
                emit(it)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val (errorMessage, causeException) = formatPipelineError(t)
            Log.e(TAG, "❌ PIPELINE ERROR at stage $currentStage: $errorMessage", t)
            emit(PipelineState.Error(currentStage, errorMessage, causeException))
        } finally {
            maskRefinement.clearPageMaskCache(image)
        }
    }.flowOn(Dispatchers.Default)

    fun executeFromDetections(
        image: Bitmap,
        customTextlines: List<Quadrilateral>,
        config: TranslationConfig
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
            executePipelineInternal(image, customTextlines, config, startTime).collect {
                emit(it)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val (errorMessage, causeException) = formatPipelineError(t)
            Log.e(TAG, "❌ PIPELINE ERROR from custom detections: $errorMessage", t)
            emit(PipelineState.Error(PipelineStage.OCR, errorMessage, causeException))
        }
    }.flowOn(Dispatchers.Default)

    /**
     * Resumes translation and rendering directly from a saved OCR + inpainting checkpoint,
     * skipping Detection, OCR, Mask Refinement, and Inpainting.
     * On translation failure, preserves the checkpoint inside [PipelineState.Error] for further retries.
     */
    fun translateFromCheckpoint(
        originalImage: Bitmap,
        sourceBlocks: List<TextBlock>,
        inpaintedImage: Bitmap,
        config: TranslationConfig,
        clearCustomFontSize: Boolean = true
    ): Flow<PipelineState> = flow {
        val startTime = System.currentTimeMillis()
        var currentStage = PipelineStage.TRANSLATION
        val effectiveConfig = resolveAutoSourceConfig(config, sourceBlocks)
        Log.i(TAG, "==================================================")
        Log.i(TAG, "▶ RESUME TRANSLATION FROM CHECKPOINT (${sourceBlocks.size} OCR blocks)")
        Log.i(TAG, "Translator: ${effectiveConfig.translator.translatorType}, Target: ${effectiveConfig.translator.targetLang}, Source: ${effectiveConfig.translator.sourceLang ?: "AUTO"}")
        Log.i(TAG, "==================================================")

        if (sourceBlocks.isEmpty()) {
            emit(PipelineState.Completed(createEmptyResult(originalImage, effectiveConfig, startTime)))
            return@flow
        }

        try {
            emit(PipelineState.Progress(currentStage, 0.45f, "Translating text via ${effectiveConfig.translator.translatorType.displayName}..."))
            val transStart = System.currentTimeMillis()
            val translator = translatorFactory.getTranslator(effectiveConfig.translator.translatorType)
            val translatedBlocks = translationBlockProcessor.translateAndVerify(
                blocks = sourceBlocks,
                translator = translator,
                config = effectiveConfig.translator,
                clearCustomFontSize = clearCustomFontSize
            )
            Log.i(TAG, "✓ [RESUME TRANSLATION] API finished in ${System.currentTimeMillis() - transStart}ms")

            currentStage = PipelineStage.RENDERING
            emit(PipelineState.Progress(currentStage, 0.85f, "Rendering translated text..."))
            val renderStart = System.currentTimeMillis()
            val (finalImage, updatedBlocks) = textRenderer.renderWithUpdatedBlocks(
                inpaintedImage,
                translatedBlocks,
                effectiveConfig.render
            )
            Log.i(TAG, "✓ [RESUME RENDERING] Completed in ${System.currentTimeMillis() - renderStart}ms")

            val totalTime = System.currentTimeMillis() - startTime
            emit(
                PipelineState.Completed(
                    TranslationResult(
                        originalImage = originalImage,
                        translatedImage = finalImage,
                        textBlocks = updatedBlocks,
                        config = effectiveConfig,
                        timestamp = startTime,
                        processingTimeMs = totalTime,
                        inpaintedImage = inpaintedImage
                    )
                )
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val (errorMessage, causeException) = formatPipelineError(t)
            Log.e(TAG, "❌ CHECKPOINT RESUME ERROR at stage $currentStage: $errorMessage", t)
            emit(
                PipelineState.Error(
                    stage = currentStage,
                    message = errorMessage,
                    cause = causeException,
                    checkpoint = if (currentStage == PipelineStage.TRANSLATION) {
                        PartialTranslationCheckpoint(sourceBlocks, inpaintedImage)
                    } else {
                        null
                    }
                )
            )
        }
    }.flowOn(Dispatchers.Default)

    private fun executePipelineInternal(
        image: Bitmap,
        textlines: List<Quadrilateral>,
        config: TranslationConfig,
        startTime: Long
    ): Flow<PipelineState> = flow {
        var currentStage = PipelineStage.TEXTLINE_MERGE
        try {
            // Wrap ogkalu block-level detections directly into TextBlocks for Hayai OCR.
            emit(PipelineState.Progress(currentStage, 0.25f, "Preparing text blocks..."))
            val initialBlocks = wrapQuadsAsBlocks(textlines)
            Log.i(TAG, "✓ [PRE-OCR] Prepared ${initialBlocks.size} block-level detections")

            // Recognize whole bubbles directly with Hayai OCR v2.7 (INT8)
            currentStage = PipelineStage.OCR
            emit(PipelineState.Progress(currentStage, 0.35f, "Reading speech bubbles (${config.ocr.ocrType.displayName})..."))
            val ocrStart = System.currentTimeMillis()
            var mergedBlocks = ocrEngine.recognizeBlocks(image, initialBlocks, config.ocr)
            Log.i(TAG, "✓ [2/7 OCR] ${config.ocr.ocrType.displayName} recognized ${mergedBlocks.size} speech bubbles in ${System.currentTimeMillis() - ocrStart}ms")

            val effectiveConfig = resolveAutoSourceConfig(config, mergedBlocks)
            if (config.translator.sourceLang == null) {
                Log.i(TAG, "✓ [2/7 AUTO SOURCE] Resolved source language: ${effectiveConfig.translator.sourceLang ?: "AUTO"}")
            }

            val isRtl = resolveReadingOrderRtl(effectiveConfig.translator.sourceLang, mergedBlocks)
            mergedBlocks = readingOrderSorter.sort(mergedBlocks, isRtl = isRtl)
            val balancedBlocks = mergedBlocks.map { block ->
                val balancedText = bracketBalancer.balance(block.text)
                block.copy(text = balancedText)
            }
            Log.i(TAG, "✓ [3/7 MERGE] Grouped into ${balancedBlocks.size} text blocks")
            if (BuildConfig.DEBUG) {
                balancedBlocks.forEachIndexed { i, b ->
                    Log.i(TAG, "   Block $i [${b.lines.size} lines]: \"${b.text}\" bounds=${b.mergedBoundingBox()}")
                }
            }

            // 4. Translation & Inpainting concurrently inside supervisorScope so a translation API
            // failure does NOT cancel inpainting — allowing instant Translation-only retry.
            currentStage = PipelineStage.TRANSLATION
            emit(PipelineState.Progress(currentStage, 0.65f, "Translating text via ${effectiveConfig.translator.translatorType.displayName}..."))

            val concurrentOutcome = runTranslationAndInpaintingConcurrently(
                runTranslation = {
                    val transStart = System.currentTimeMillis()
                    val translator = translatorFactory.getTranslator(effectiveConfig.translator.translatorType)
                    translationBlockProcessor.translateAndVerify(
                        blocks = balancedBlocks,
                        translator = translator,
                        config = effectiveConfig.translator,
                        clearCustomFontSize = false
                    ).also {
                        Log.i(TAG, "✓ [4/7 TRANSLATION] API finished in ${System.currentTimeMillis() - transStart}ms")
                    }
                },
                runInpainting = {
                    performInpainting(image, textlines, effectiveConfig.inpainter, isAsync = true)
                },
                onTranslationSucceeded = {
                    currentStage = PipelineStage.INPAINTING
                    emit(PipelineState.Progress(currentStage, 0.85f, "Finishing inpainting and preparing layout..."))
                }
            )

            val transErr = concurrentOutcome.translationFailure
            if (transErr != null) {
                val (errorMessage, causeException) = formatPipelineError(transErr)
                val savedInpainted = concurrentOutcome.inpainted
                val checkpoint = if (savedInpainted != null && balancedBlocks.isNotEmpty()) {
                    Log.w(TAG, "⚠ Translation failed ($errorMessage); checkpoint preserved (${balancedBlocks.size} OCR blocks + inpainted image)")
                    PartialTranslationCheckpoint(
                        sourceBlocks = balancedBlocks,
                        inpaintedImage = savedInpainted
                    )
                } else {
                    if (savedInpainted != null && !savedInpainted.isRecycled) {
                        runCatching { savedInpainted.recycle() }
                    }
                    null
                }
                emit(
                    PipelineState.Error(
                        stage = PipelineStage.TRANSLATION,
                        message = errorMessage,
                        cause = causeException,
                        checkpoint = checkpoint
                    )
                )
                return@flow
            }

            val inpaintErr = concurrentOutcome.inpaintingFailure
            if (inpaintErr != null) {
                currentStage = PipelineStage.INPAINTING
                throw inpaintErr
            }

            val inpaintedImage = concurrentOutcome.inpainted
                ?: throw IllegalStateException("Inpainting did not produce a bitmap")
            val translatedBlocks = concurrentOutcome.translatedBlocks
                ?: throw IllegalStateException("Translation did not produce text blocks")

            // 7. Rendering
            currentStage = PipelineStage.RENDERING
            emit(PipelineState.Progress(currentStage, 0.95f, "Rendering translated text..."))
            val renderStart = System.currentTimeMillis()
            val (finalImage, updatedBlocks) = textRenderer.renderWithUpdatedBlocks(inpaintedImage, translatedBlocks, effectiveConfig.render)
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
                        config = effectiveConfig,
                        timestamp = startTime,
                        processingTimeMs = totalTime,
                        inpaintedImage = inpaintedImage
                    )
                )
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val (errorMessage, causeException) = formatPipelineError(t)
            Log.e(TAG, "❌ PIPELINE ERROR at stage $currentStage: $errorMessage", t)
            emit(PipelineState.Error(currentStage, errorMessage, causeException))
        } finally {
            maskRefinement.clearPageMaskCache(image)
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
        if (t is OutOfMemoryError) {
            com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry.trimAll()
            System.gc()
        }
        val errorMessage = com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter.formatThrowable(t)
        val causeException = if (t is Exception) t else Exception(errorMessage, t)
        return errorMessage to causeException
    }

    private suspend fun performInpainting(
        image: Bitmap,
        textlines: List<Quadrilateral>,
        config: InpaintConfig,
        isAsync: Boolean
    ): Bitmap {
        val mode = if (isAsync) "ASYNC" else "SEQUENTIAL"
        val maskStart = System.currentTimeMillis()
        if (inpainter is AotInpainter) {
            val refinedMat = maskRefinement.refineToMat(
                textlines = textlines,
                config = config,
                fallbackWidth = image.width,
                fallbackHeight = image.height,
                sourceImage = image
            )
            Log.i(TAG, "✓ [$mode MASK REFINEMENT] Completed in ${System.currentTimeMillis() - maskStart}ms")

            if (refinedMat == null) {
                return image.copy(Bitmap.Config.ARGB_8888, false)
            }
            val inpaintStart = System.currentTimeMillis()
            val inpainted = try {
                inpainter.inpaintWithMat(image, refinedMat, config)
            } finally {
                refinedMat.release()
            }
            Log.i(TAG, "✓ [$mode INPAINTING] Completed in ${System.currentTimeMillis() - inpaintStart}ms")
            return inpainted
        }

        val refinedMask = maskRefinement.refine(
            textlines = textlines,
            config = config,
            fallbackWidth = image.width,
            fallbackHeight = image.height,
            sourceImage = image
        )
        Log.i(TAG, "✓ [$mode MASK REFINEMENT] Completed in ${System.currentTimeMillis() - maskStart}ms")

        val inpaintStart = System.currentTimeMillis()
        val inpainted = try {
            inpainter.inpaint(image, refinedMask, config)
        } finally {
            if (!refinedMask.isRecycled) refinedMask.recycle()
        }
        Log.i(TAG, "✓ [$mode INPAINTING] Completed in ${System.currentTimeMillis() - inpaintStart}ms")
        return inpainted
    }
}
