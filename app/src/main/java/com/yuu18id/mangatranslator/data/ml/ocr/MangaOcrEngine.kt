package com.yuu18id.mangatranslator.data.ml.ocr

import ai.onnxruntime.OnnxTensor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import com.yuu18id.mangatranslator.data.ml.OcrEngine
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.OcrConfig
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

@Singleton
class MangaOcrEngine @Inject constructor(
    private val modelManager: OnnxModelManager,
    private val preProcessor: OcrPreProcessor,
    private val tokenizer: MangaOcrTokenizer,
    private val ctcOcrEngine: CtcOcrEngine,
    private val colorExtractor: ColorExtractor
) : OcrEngine {

    companion object {
        private const val TAG = "MangaTranslator"
        private const val TARGET_IMAGE_SIZE = 224
        private const val MAX_GENERATION_LENGTH = 100
        private val mutex = Mutex()

        /** Returns the token ID (index in 0 until [count]) with the largest logit value. */
        internal fun findArgMaxTokenId(logits: FloatArray, count: Int): Long {
            var maxLogit = Float.NEGATIVE_INFINITY
            var bestTokenId = 0L
            for (v in 0 until count) {
                val logit = logits[v]
                if (logit > maxLogit) {
                    maxLogit = logit
                    bestTokenId = v.toLong()
                }
            }
            return bestTokenId
        }

        /**
         * Detects repetitive token generation loops:
         * 1. Single token repetition:
         *    - Punctuation (ellipsis, dots, etc.) is allowed up to 12 consecutive occurrences.
         *    - Content tokens are restricted to 5 consecutive occurrences.
         * 2. 2-token cycle repetition: [A, B, A, B, A, B] (3 cycles = 6 tokens).
         * 3. 3-token cycle repetition: [A, B, C, A, B, C, A, B, C] (3 cycles = 9 tokens).
         */
        internal fun hasRepetitiveTokenLoop(
            generatedTokenIds: List<Long>,
            nextTokenId: Long,
            isPunctuation: Boolean
        ): Boolean {
            val singleThreshold = if (isPunctuation) 12 else 5
            if (generatedTokenIds.size >= singleThreshold &&
                generatedTokenIds.takeLast(singleThreshold).all { it == nextTokenId }) {
                return true
            }

            val candidateList = generatedTokenIds + nextTokenId

            // Check 2-token cycle repetition (length 6): [A, B, A, B, A, B]
            if (candidateList.size >= 6) {
                val last6 = candidateList.takeLast(6)
                if (last6[0] == last6[2] && last6[2] == last6[4] &&
                    last6[1] == last6[3] && last6[3] == last6[5] &&
                    last6[0] != last6[1]) {
                    return true
                }
            }

            // Check 3-token cycle repetition (length 9): [A, B, C, A, B, C, A, B, C]
            if (candidateList.size >= 9) {
                val last9 = candidateList.takeLast(9)
                if (last9[0] == last9[3] && last9[3] == last9[6] &&
                    last9[1] == last9[4] && last9[4] == last9[7] &&
                    last9[2] == last9[5] && last9[5] == last9[8] &&
                    (last9[0] != last9[1] || last9[1] != last9[2])) {
                    return true
                }
            }

            return false
        }

        /**
         * Determines whether a block is a dense multi-column narrative box requiring line-by-line decoding.
         * - Blocks with 1 line are always processed as single crops.
         * - Standard dialogue bubbles with 2 or 3 short lines are processed as single bubble crops.
         * - Tall narrative boxes (>= 4 lines, 3 lines >= 280px, or 2 lines >= 320px tall / >= 26 chars)
         *   are processed line-by-line to prevent vertical ViT resolution compression.
         */
        internal fun isDenseMultiLineBlock(block: TextBlock): Boolean {
            if (block.lines.size >= 4) return true
            if (block.lines.size <= 1) return false

            // Vertical bubbles with a narrow dots-only column (e.g. leading "……"
            // must go line-by-line: single-crop ViT stretch collapses kanji and
            // the decoder loops on "…" then early-breaks into dots-only output.
            if (block.isVertical && block.lines.size in 2..3 && hasNarrowDotsColumn(block)) {
                return true
            }

            val maxLineLength = block.lines.maxOfOrNull { line ->
                if (block.isVertical) line.localHeight() else line.localWidth()
            } ?: 0f

            val estChars = block.lines.sumOf { line ->
                val w = line.localWidth()
                val h = line.localHeight()
                val majorAxis = if (block.isVertical) h else w
                val minorAxis = max(1f, if (block.isVertical) w else h)
                (majorAxis / minorAxis).toDouble()
            }

            // 3-line blocks: dense if line length >= 280px or total estimated chars >= 30
            if (block.lines.size == 3) {
                return estChars >= 30.0 || maxLineLength >= 280f
            }

            // 2-line blocks: dense if exceptionally tall narrative columns (>= 320px tall, ~15+ kanji)
            // or high character count (>= 26 chars)
            if (block.lines.size == 2) {
                return maxLineLength >= 320f || estChars >= 26.0
            }

            return false
        }

        /**
         * Detects a narrow dots-column candidate inside a vertical block
         * (e.g. leading "…… / ………ッ" stacked vertically).
         *
         * Heuristic: narrowest line <= 14px absolute or < 45% of median line
         * thickness, and tall (major/minor >= 3.0) so small furigana is not
         * misclassified.
         */
        internal fun hasNarrowDotsColumn(block: TextBlock): Boolean {
            if (block.lines.size < 2) return false
            val thicknesses = block.lines.map { line ->
                if (block.isVertical) line.localWidth() else line.localHeight()
            }
            if (thicknesses.isEmpty()) return false
            val sorted = thicknesses.sorted()
            val median = sorted[sorted.size / 2]
            val minW = sorted.first()
            if (!(minW <= 14f || (median > 0f && minW / median < 0.45f))) {
                return false
            }
            val narrowLine = block.lines.minByOrNull { line ->
                if (block.isVertical) line.localWidth() else line.localHeight()
            } ?: return false
            val nw = narrowLine.localWidth()
            val nh = narrowLine.localHeight()
            val major = if (block.isVertical) nh else nw
            val minor = max(1f, if (block.isVertical) nw else nh)
            // Require tall column (>= 60px) so small furigana (e.g. 10x30) is not misclassified.
            return major / minor >= 3.0f && major >= 60f
        }

        /**
         * Merges sequentially decoded line texts, trimming overlapping substrings or repeated prefixes/suffixes
         * caused by neighboring column bleeding.
         */
        internal fun mergeOverlappingLines(lines: List<String>, isVertical: Boolean): String {
            if (lines.isEmpty()) return ""
            val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return ""
            if (cleaned.size == 1) return cleaned[0]

            val result = StringBuilder(cleaned[0])

            for (i in 1 until cleaned.size) {
                val next = cleaned[i]
                val currentStr = result.toString()

                // Case 1: Next line is completely contained inside current string
                if (currentStr.contains(next)) {
                    continue
                }

                // Case 2: What we already have is completely contained at the start of next line
                if (next.startsWith(currentStr)) {
                    result.clear()
                    result.append(next)
                    continue
                }

                // Case 3: Suffix of current matches prefix of next (min overlap >= 2 chars)
                var maxOverlap = 0
                val checkLimit = min(currentStr.length, next.length)
                for (len in checkLimit downTo 2) {
                    val suffix = currentStr.takeLast(len)
                    val prefix = next.take(len)
                    if (suffix == prefix) {
                        maxOverlap = len
                        break
                    }
                }

                if (maxOverlap > 0) {
                    result.append(next.substring(maxOverlap))
                } else {
                    if (!isVertical) {
                        result.append(" ")
                    }
                    result.append(next)
                }
            }

            return result.toString()
        }
    }

    override suspend fun recognize(
        image: Bitmap,
        textRegions: List<Quadrilateral>,
        config: OcrConfig
    ): List<Quadrilateral> = withContext(Dispatchers.Default) {
        if (textRegions.isEmpty()) return@withContext emptyList()

        // Check if full FP32 Manga-OCR models exist
        val encoderExists = modelManager.isModelDownloaded(OnnxModelManager.ModelType.MANGA_OCR_ENCODER)
        val decoderExists = modelManager.isModelDownloaded(OnnxModelManager.ModelType.MANGA_OCR_DECODER)

        if (!encoderExists || !decoderExists) {
            Log.w(TAG, "⚠ Manga-OCR full FP32 models not found on disk. Falling back to default CTC OCR.")
            return@withContext ctcOcrEngine.recognize(image, textRegions, config)
        }

        tokenizer.ensureLoaded()

        mutex.withLock {
            val env = modelManager.ortEnvironment
            val encoderSession = modelManager.createSession(OnnxModelManager.ModelType.MANGA_OCR_ENCODER, useNnapi = false)
            val decoderSession = modelManager.createSession(OnnxModelManager.ModelType.MANGA_OCR_DECODER, useNnapi = false)

            val outRegions = mutableListOf<Quadrilateral>()
            val workspace = createWorkspace()

            try {
                for (region in textRegions) {
                    val crop = preProcessor.cropForMangaOcr(image, region)
                    if (crop.width < 8 || crop.height < 8) {
                        outRegions.add(region.copy(text = "", prob = 0f))
                        if (!crop.isRecycled) crop.recycle()
                        continue
                    }

                    try {
                        val (recognizedText, colors) = decodeCrop(
                            crop = crop,
                            env = env,
                            encoderSession = encoderSession,
                            decoderSession = decoderSession,
                            workspace = workspace
                        )

                        val updatedRegion = region.copy(
                            text = recognizedText,
                            prob = 0.95f,
                            fgColor = colors.fg,
                            bgColor = colors.bg
                        )
                        outRegions.add(updatedRegion)
                        Log.d(TAG, "   [Manga-OCR] cropSize=${crop.width}x${crop.height} => \"$recognizedText\" fg=(${colors.fg.joinToString()}) bg=(${colors.bg.joinToString()})")

                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        Log.e(TAG, "❌ Manga-OCR failed on crop: ${e.message}", e)
                        outRegions.add(region.copy(text = "", prob = 0f))
                    } finally {
                        if (!crop.isRecycled) {
                            crop.recycle()
                        }
                    }
                }
            } finally {
                workspace.recycle()
            }

            outRegions
        }
    }

    override suspend fun recognizeBlocks(
        image: Bitmap,
        blocks: List<TextBlock>,
        config: OcrConfig
    ): List<TextBlock> = withContext(Dispatchers.Default) {
        if (blocks.isEmpty()) return@withContext emptyList()

        val encoderExists = modelManager.isModelDownloaded(OnnxModelManager.ModelType.MANGA_OCR_ENCODER)
        val decoderExists = modelManager.isModelDownloaded(OnnxModelManager.ModelType.MANGA_OCR_DECODER)

        if (!encoderExists || !decoderExists) {
            Log.w(TAG, "⚠ Manga-OCR full FP32 models not found on disk. Falling back to default CTC OCR.")
            return@withContext ctcOcrEngine.recognizeBlocks(image, blocks, config)
        }

        tokenizer.ensureLoaded()

        mutex.withLock {
            val env = modelManager.ortEnvironment
            val encoderSession = modelManager.createSession(OnnxModelManager.ModelType.MANGA_OCR_ENCODER, useNnapi = false)
            val decoderSession = modelManager.createSession(OnnxModelManager.ModelType.MANGA_OCR_DECODER, useNnapi = false)

            val outBlocks = mutableListOf<TextBlock>()
            val workspace = createWorkspace()

            try {
                for (block in blocks) {
                    // Adaptive OCR Routing:
                    // - Normal speech bubbles (<= 2 lines or 3 short lines): process as single bubble crop (fast + accurate with generous padding).
                    // - Dense multi-column narrative boxes (>= 4 lines or 3 long/dense lines): process line-by-line to prevent ViT patch resolution collapse and hallucination.
                    val isDenseMultiColumn = isDenseMultiLineBlock(block)

                    if (!isDenseMultiColumn) {
                        val crop = preProcessor.cropBlockForMangaOcr(image, block)
                        if (crop.width < 8 || crop.height < 8) {
                            outBlocks.add(block.copy(text = ""))
                            if (!crop.isRecycled) crop.recycle()
                            continue
                        }

                        try {
                            var (recognizedText, colors) = decodeCrop(
                                crop = crop,
                                env = env,
                                encoderSession = encoderSession,
                                decoderSession = decoderSession,
                                workspace = workspace
                            )
                            val aspect = crop.width.toFloat() / max(1, crop.height)
                            Log.i(TAG, "   [Manga-OCR Bubble] size=${crop.width}x${crop.height} aspect=%.2f, lines=${block.lines.size} => \"$recognizedText\"".format(aspect))

                            // Dots-only fallback: single-crop ViT often collapses on leading
                            // "……" vertical columns (e.g. 119x168 => "....."). Retry line-by-line
                            // with tight perpendicular padding, keep kanji lines, drop dots lines.
                            // If nothing meaningful remains, return "" so downstream skips
                            // LLM + render instead of giant vertical ".....".
                            if (TextPostProcessor.isDotsOnlyOrEmpty(recognizedText) && block.lines.size >= 2) {
                                Log.w(TAG, "   [Manga-OCR Bubble] dots-only \"$recognizedText\" -> retry line-by-line (lines=${block.lines.size})")
                                if (!crop.isRecycled) crop.recycle()
                                val retryLines = mutableListOf<Quadrilateral>()
                                val retryTexts = mutableListOf<String>()
                                var retryColors: TextColor? = null
                                for (line in block.lines) {
                                    val lineCrop = preProcessor.cropForMangaOcr(image, line)
                                    if (lineCrop.width < 8 || lineCrop.height < 8) {
                                        retryLines.add(line.copy(text = "", prob = 0f))
                                        if (!lineCrop.isRecycled) lineCrop.recycle()
                                        continue
                                    }
                                    try {
                                        val (lineText, lineColors) = decodeCrop(
                                            crop = lineCrop,
                                            env = env,
                                            encoderSession = encoderSession,
                                            decoderSession = decoderSession,
                                            workspace = workspace
                                        )
                                        if (retryColors == null) retryColors = lineColors
                                        retryLines.add(
                                            line.copy(
                                                text = lineText,
                                                prob = 0.95f,
                                                fgColor = lineColors.fg,
                                                bgColor = lineColors.bg
                                            )
                                        )
                                        if (lineText.isNotBlank() && !TextPostProcessor.isDotsOnlyOrEmpty(lineText)) {
                                            retryTexts.add(lineText.trim())
                                        }
                                        Log.i(TAG, "      [Manga-OCR Retry Line] size=${lineCrop.width}x${lineCrop.height} => \"$lineText\"")
                                    } catch (e: Exception) {
                                        if (e is kotlinx.coroutines.CancellationException) throw e
                                        Log.e(TAG, "❌ Manga-OCR retry failed on line: ${e.message}", e)
                                        retryLines.add(line.copy(text = "", prob = 0f))
                                    } finally {
                                        if (!lineCrop.isRecycled) lineCrop.recycle()
                                    }
                                }
                                val joinedRetry = mergeOverlappingLines(retryTexts, block.isVertical)
                                if (joinedRetry.isNotBlank() && !TextPostProcessor.isDotsOnlyOrEmpty(joinedRetry)) {
                                    val finalColors = retryColors ?: colors
                                    val retryUpdatedLines = retryLines.map { l ->
                                        l.copy(fgColor = finalColors.fg, bgColor = finalColors.bg)
                                    }
                                    outBlocks.add(
                                        block.copy(
                                            text = joinedRetry,
                                            fgColor = finalColors.fg,
                                            bgColor = finalColors.bg,
                                            lines = retryUpdatedLines
                                        )
                                    )
                                    Log.i(TAG, "   [Manga-OCR Bubble Retry OK] lines=${block.lines.size} => \"$joinedRetry\"")
                                } else {
                                    outBlocks.add(block.copy(text = ""))
                                    Log.w(TAG, "   [Manga-OCR Bubble Retry] still dots-only/empty, marking blank to skip LLM+render")
                                }
                                continue
                            }

                            val updatedLines = block.lines.map { line ->
                                line.copy(fgColor = colors.fg, bgColor = colors.bg)
                            }

                            val updatedBlock = block.copy(
                                text = recognizedText,
                                fgColor = colors.fg,
                                bgColor = colors.bg,
                                lines = updatedLines
                            )
                            outBlocks.add(updatedBlock)

                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            Log.e(TAG, "❌ Manga-OCR failed on bubble crop: ${e.message}", e)
                            outBlocks.add(block.copy(text = ""))
                        } finally {
                            if (!crop.isRecycled) {
                                crop.recycle()
                            }
                        }
                    } else {
                        Log.i(TAG, "   [Manga-OCR Adaptive] Block has ${block.lines.size} lines -> processing line-by-line to prevent hallucination")
                        val updatedLines = mutableListOf<Quadrilateral>()
                        val lineTexts = mutableListOf<String>()
                        var blockColors: TextColor? = null

                        for (line in block.lines) {
                            val crop = preProcessor.cropForMangaOcr(image, line)
                            if (crop.width < 8 || crop.height < 8) {
                                updatedLines.add(line.copy(text = "", prob = 0f))
                                if (!crop.isRecycled) crop.recycle()
                                continue
                            }

                            try {
                                val (lineText, colors) = decodeCrop(
                                    crop = crop,
                                    env = env,
                                    encoderSession = encoderSession,
                                    decoderSession = decoderSession,
                                    workspace = workspace
                                )
                                if (blockColors == null) blockColors = colors
                                updatedLines.add(line.copy(
                                    text = lineText,
                                    prob = 0.95f,
                                    fgColor = colors.fg,
                                    bgColor = colors.bg
                                ))
                                if (lineText.isNotBlank() && !TextPostProcessor.isDotsOnlyOrEmpty(lineText)) {
                                    lineTexts.add(lineText.trim())
                                } else if (TextPostProcessor.isDotsOnlyOrEmpty(lineText) && lineText.isNotBlank()) {
                                    Log.w(TAG, "      [Manga-OCR Line] dots-only \"$lineText\" dropped, keeping kanji lines")
                                }
                                Log.i(TAG, "      [Manga-OCR Line] size=${crop.width}x${crop.height} => \"$lineText\"")
                            } catch (e: Exception) {
                                if (e is kotlinx.coroutines.CancellationException) throw e
                                Log.e(TAG, "❌ Manga-OCR failed on line crop: ${e.message}", e)
                                updatedLines.add(line.copy(text = "", prob = 0f))
                            } finally {
                                if (!crop.isRecycled) {
                                    crop.recycle()
                                }
                            }
                        }

                        val joinedText = mergeOverlappingLines(lineTexts, block.isVertical)
                        val finalColors = blockColors ?: TextColor(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255))
                        val updatedBlock = block.copy(
                            text = joinedText,
                            fgColor = finalColors.fg,
                            bgColor = finalColors.bg,
                            lines = updatedLines
                        )
                        outBlocks.add(updatedBlock)
                        Log.i(TAG, "   [Manga-OCR Dense Block Result] lines=${block.lines.size} => \"$joinedText\"")
                    }
                }
            } finally {
                workspace.recycle()
            }

            outBlocks
        }
    }

    /**
     * Reusable pre-allocated native/primitive scratch buffers for decoding all crops of a page
     * sequentially under [mutex], eliminating per-crop 224x224 bitmap and multi-D array churn.
     */
    private class MangaOcrWorkspace {
        private val planeSize = TARGET_IMAGE_SIZE * TARGET_IMAGE_SIZE
        val vitScratchBitmap: Bitmap = Bitmap.createBitmap(TARGET_IMAGE_SIZE, TARGET_IMAGE_SIZE, Bitmap.Config.ARGB_8888)
        val vitCanvas: Canvas = Canvas(vitScratchBitmap)
        val vitPixels: IntArray = IntArray(planeSize)
        val vitTensorArray: FloatArray = FloatArray(3 * planeSize)
        val vitFloatBuffer: FloatBuffer = ByteBuffer
            .allocateDirect(3 * planeSize * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

        val inputIdsScratch: LongArray = LongArray(MAX_GENERATION_LENGTH + 1)
        val inputIdsBuffer: LongBuffer = ByteBuffer
            .allocateDirect((MAX_GENERATION_LENGTH + 1) * 8)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()

        private var hiddenFloats: FloatArray? = null
        private var hiddenFloatBuffer: FloatBuffer? = null
        private var logitsRow: FloatArray? = null

        fun ensureHiddenArray(size: Int): FloatArray {
            val existing = hiddenFloats
            if (existing != null && existing.size >= size) return existing
            return FloatArray(size).also { hiddenFloats = it }
        }

        fun ensureHiddenBuffer(size: Int): FloatBuffer {
            val existing = hiddenFloatBuffer
            if (existing != null && existing.capacity() >= size) return existing
            return ByteBuffer.allocateDirect(size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .also { hiddenFloatBuffer = it }
        }

        fun ensureLogitsRow(vocabSize: Int): FloatArray {
            val existing = logitsRow
            if (existing != null && existing.size >= vocabSize) return existing
            return FloatArray(vocabSize).also { logitsRow = it }
        }

        fun recycle() {
            if (!vitScratchBitmap.isRecycled) {
                vitScratchBitmap.recycle()
            }
        }
    }

    private fun createWorkspace(): MangaOcrWorkspace = MangaOcrWorkspace()

    private suspend fun decodeCrop(
        crop: Bitmap,
        env: ai.onnxruntime.OrtEnvironment,
        encoderSession: ai.onnxruntime.OrtSession,
        decoderSession: ai.onnxruntime.OrtSession,
        workspace: MangaOcrWorkspace
    ): Pair<String, TextColor> {
        var encoderInputTensor: OnnxTensor? = null
        var encoderResult: ai.onnxruntime.OrtSession.Result? = null

        try {
            // 1. Prepare 224x224 normalized input for ViT encoder directly into reusable FloatBuffer
            prepareViTInput(crop, workspace)
            encoderInputTensor = OnnxTensor.createTensor(
                env,
                workspace.vitFloatBuffer,
                longArrayOf(1L, 3L, TARGET_IMAGE_SIZE.toLong(), TARGET_IMAGE_SIZE.toLong())
            )

            val encoderInputName = encoderSession.inputNames.iterator().next()
            encoderResult = encoderSession.run(mapOf(encoderInputName to encoderInputTensor))

            val encoderOutput = encoderResult.get(0) as OnnxTensor
            val encoderOutBuf = encoderOutput.floatBuffer
            val encoderShape = encoderOutput.info.shape
            val hiddenCount = encoderOutBuf.remaining()
            val hiddenArr = workspace.ensureHiddenArray(hiddenCount)
            encoderOutBuf.get(hiddenArr, 0, hiddenCount)
            val hiddenBuf = workspace.ensureHiddenBuffer(hiddenCount)
            hiddenBuf.clear()
            hiddenBuf.put(hiddenArr, 0, hiddenCount)
            hiddenBuf.flip()

            // Close encoder tensor and result immediately to free encoder session memory
            encoderInputTensor.close()
            encoderInputTensor = null
            encoderResult.close()
            encoderResult = null

            // 2. Autoregressive greedy decoding loop
            val generatedTokenIds = mutableListOf<Long>()
            var seqLen = 1
            workspace.inputIdsScratch[0] = MangaOcrTokenizer.CLS_TOKEN_ID // BOS = 2L

            val hiddenStateTensor = OnnxTensor.createTensor(env, hiddenBuf, encoderShape)
            try {
                for (step in 0 until MAX_GENERATION_LENGTH) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    workspace.inputIdsBuffer.clear()
                    workspace.inputIdsBuffer.put(workspace.inputIdsScratch, 0, seqLen)
                    workspace.inputIdsBuffer.flip()
                    val inputIdsTensor = OnnxTensor.createTensor(
                        env,
                        workspace.inputIdsBuffer,
                        longArrayOf(1L, seqLen.toLong())
                    )

                    val decoderInputs = mapOf(
                        "input_ids" to inputIdsTensor,
                        "encoder_hidden_states" to hiddenStateTensor
                    )

                    var decoderResult: ai.onnxruntime.OrtSession.Result? = null
                    try {
                        decoderResult = decoderSession.run(decoderInputs)
                        val logitsTensor = decoderResult.get(0) as OnnxTensor
                        val logitsBuffer = logitsTensor.floatBuffer
                        val vocabSize = logitsTensor.info.shape[2].toInt()

                        // Bulk-copy final timestep logits once instead of 6,144+ per-element JNI calls
                        val logitsRow = workspace.ensureLogitsRow(vocabSize)
                        logitsBuffer.position((seqLen - 1) * vocabSize)
                        logitsBuffer.get(logitsRow, 0, vocabSize)
                        val bestTokenId = findArgMaxTokenId(logitsRow, vocabSize)

                        if (bestTokenId == MangaOcrTokenizer.SEP_TOKEN_ID) {
                            break // EOS reached
                        }

                        // Avoid infinite single-token and multi-token cycle loops.
                        val isPunct = try {
                            tokenizer.isPunctuationToken(bestTokenId)
                        } catch (_: Exception) {
                            false
                        }
                        if (hasRepetitiveTokenLoop(generatedTokenIds, bestTokenId, isPunct)) {
                            Log.w(TAG, "   [Manga-OCR Early Stopping] Repetitive token loop detected at step $step (token=$bestTokenId, punct=$isPunct)")
                            break
                        }

                        generatedTokenIds.add(bestTokenId)
                        workspace.inputIdsScratch[seqLen++] = bestTokenId
                    } finally {
                        inputIdsTensor.close()
                        decoderResult?.close()
                    }
                }
            } finally {
                hiddenStateTensor.close()
            }

            val recognizedText = tokenizer.decode(generatedTokenIds)
            val colors = colorExtractor.extractColorsFromBitmap(crop)
            return Pair(recognizedText, colors)
        } finally {
            encoderInputTensor?.close()
            encoderResult?.close()
        }
    }

    private fun prepareViTInput(
        crop: Bitmap,
        workspace: MangaOcrWorkspace
    ) {
        // Aspect-preserving letterbox (was: direct 224x224 stretch).
        // Direct stretch squashes tall vertical bubbles (e.g. 119x168, 121x206)
        // into squares: kanji strokes collapse while "……" dots survive as blobs,
        // causing dots-only "....." hallucinations. Letterbox keeps stroke geometry
        // by scaling longest side to 224 and padding with white (paper).
        val planeSize = TARGET_IMAGE_SIZE * TARGET_IMAGE_SIZE
        val pixels = workspace.vitPixels

        if (crop.width == TARGET_IMAGE_SIZE && crop.height == TARGET_IMAGE_SIZE) {
            crop.getPixels(pixels, 0, TARGET_IMAGE_SIZE, 0, 0, TARGET_IMAGE_SIZE, TARGET_IMAGE_SIZE)
        } else {
            val scale = min(
                TARGET_IMAGE_SIZE.toFloat() / crop.width,
                TARGET_IMAGE_SIZE.toFloat() / crop.height
            )
            val newW = max(1, (crop.width * scale).toInt())
            val newH = max(1, (crop.height * scale).toInt())
            val scaled = Bitmap.createScaledBitmap(crop, newW, newH, true)
            try {
                workspace.vitCanvas.drawColor(Color.WHITE)
                val left = (TARGET_IMAGE_SIZE - newW) / 2f
                val top = (TARGET_IMAGE_SIZE - newH) / 2f
                workspace.vitCanvas.drawBitmap(scaled, left, top, null)
                workspace.vitScratchBitmap.getPixels(pixels, 0, TARGET_IMAGE_SIZE, 0, 0, TARGET_IMAGE_SIZE, TARGET_IMAGE_SIZE)
            } finally {
                if (scaled !== crop && !scaled.isRecycled) {
                    scaled.recycle()
                }
            }
        }

        val inv127 = 1.0f / 127.5f // Normalize [0, 255] to [-1.0, 1.0]
        val tensorArray = workspace.vitTensorArray
        val gOffset = planeSize
        val bOffset = 2 * planeSize

        for (i in 0 until planeSize) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF

            // Color manga support: Manga-OCR was trained on grayscale Manga109 (R = G = B).
            // Colored inks (magenta, pink, cyan, blue) on light speech bubbles have high reflectance
            // in some channels (e.g. pink has R ~ 224, making it invisible in red channel).
            // min(r, min(g, b)) extracts the true ink stroke density across all colors.
            // Copying it to R=G=B produces sharp black ink on clean paper without channel conflict.
            val inkVal = min(r, min(g, b))
            val normVal = (inkVal * inv127) - 1.0f

            tensorArray[i] = normVal
            tensorArray[gOffset + i] = normVal
            tensorArray[bOffset + i] = normVal
        }

        workspace.vitFloatBuffer.clear()
        workspace.vitFloatBuffer.put(tensorArray)
        workspace.vitFloatBuffer.flip()
    }
}