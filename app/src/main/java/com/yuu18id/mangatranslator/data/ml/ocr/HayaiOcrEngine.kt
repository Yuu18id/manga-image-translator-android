package com.yuu18id.mangatranslator.data.ml.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.yuu18id.mangatranslator.data.mask.ComicTextMaskSegmenter
import com.yuu18id.mangatranslator.data.ml.OcrEngine
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.ml.OpenCvInitializer
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimmable
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.OcrConfig
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextColor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat

/**
 * On-device Hayai OCR v2.7 Supernova (INT8) engine using SigLIP2 NaFlex visual prefill
 * paired with a KV-cached 12-layer causal GQA decoder (`hayai_prefill_int8.onnx` +
 * `hayai_decode_int8.onnx`).
 */
@Singleton
class HayaiOcrEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelManager: OnnxModelManager,
    private val preProcessor: OcrPreProcessor,
    private val tokenizer: HayaiTokenizer,
    private val colorExtractor: ColorExtractor,
    private val roiMaskSegmenter: ComicTextMaskSegmenter
) : OcrEngine, ScratchMemoryTrimmable {

    companion object {
        private const val TAG = "MangaTranslator"
        private const val CONFIG_ASSET_PATH = "models/hayai_onnx_config.json"
        private const val CONFIG_FILENAME = "hayai_onnx_config.json"
        private const val POS_EMBED_ASSET_PATH = "models/hayai_pos_embedding.npy"
        private const val POS_EMBED_FILENAME = "hayai_pos_embedding.npy"
        private const val MAX_GENERATION_LENGTH = 256
        private const val DENSE_SPLIT_MIN_CROP_AREA = 32_000L
        private const val DENSE_SPLIT_MIN_SHORT_SIDE = 115
        private const val DENSE_CHUNK_MAX_PATCHES = 384
        private val DEFAULT_COLORS = TextColor(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255))

        private val mutex = Mutex()

        internal fun findArgMaxTokenId(logits: FloatArray, count: Int): Long {
            var bestIdx = 0
            var bestVal = Float.NEGATIVE_INFINITY
            val limit = min(count, logits.size)
            for (i in 0 until limit) {
                if (logits[i] > bestVal) {
                    bestVal = logits[i]
                    bestIdx = i
                }
            }
            return bestIdx.toLong()
        }

        internal fun mergeOverlappingLines(lines: List<String>, isVertical: Boolean): String {
            val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return ""
            val sb = StringBuilder(cleaned[0])
            for (i in 1 until cleaned.size) {
                val prev = sb.toString()
                val curr = cleaned[i]
                var overlap = 0
                val maxCheck = min(prev.length, curr.length)
                for (k in maxCheck downTo 2) {
                    if (prev.endsWith(curr.substring(0, k))) {
                        overlap = k
                        break
                    }
                }
                if (overlap > 0) {
                    sb.append(curr.substring(overlap))
                } else {
                    if (!isVertical) {
                        sb.append(' ')
                    }
                    sb.append(curr)
                }
            }
            return sb.toString()
        }

        /**
         * Hayai natively transcribes multi-line dialogue and dense vertical/horizontal blocks
         * in a single pass via NaFlex dynamic patching (`max_patches = "auto"` up to 384).
         * Only genuinely huge multi-column boxes (>= 5 lines and > 600px major axis / large area)
         * drop down to line-by-line decoding so glyph strokes stay legible.
         */
        internal fun isExtremeDenseBlock(block: TextBlock): Boolean {
            if (block.lines.size < 5) return false
            val bounds = block.mergedBoundingBox()
            val maxDim = max(bounds.width(), bounds.height())
            val area = bounds.width() * bounds.height()
            return maxDim >= 600f && area >= 150_000f
        }

        /**
         * Conservative runaway loop guard respecting Hayai's `repetition_penalty = 1.0` contract
         * so legitimate CJK reduplication (e.g. `ドキドキ`) and manga ellipses (`……`) are preserved.
         */
        internal fun hasRepetitiveTokenLoop(
            generatedTokenIds: List<Long>,
            nextTokenId: Long,
            isPunctuation: Boolean
        ): Boolean {
            val size = generatedTokenIds.size
            val singleThreshold = if (isPunctuation) 14 else 6
            if (size >= singleThreshold) {
                var allSame = true
                for (i in (size - singleThreshold) until size) {
                    if (generatedTokenIds[i] != nextTokenId) {
                        allSame = false
                        break
                    }
                }
                if (allSame) return true
            }

            val totalLen = size + 1
            fun tokenAt(idx: Int): Long = if (idx < size) generatedTokenIds[idx] else nextTokenId

            if (totalLen >= 8) {
                val base = totalLen - 8
                val a = tokenAt(base)
                val b = tokenAt(base + 1)
                if (a != b &&
                    tokenAt(base + 2) == a && tokenAt(base + 4) == a && tokenAt(base + 6) == a &&
                    tokenAt(base + 3) == b && tokenAt(base + 5) == b && tokenAt(base + 7) == b
                ) {
                    return true
                }
            }

            if (totalLen >= 12) {
                val base = totalLen - 12
                val c0 = tokenAt(base)
                val c1 = tokenAt(base + 1)
                val c2 = tokenAt(base + 2)
                if ((c0 != c1 || c1 != c2) &&
                    tokenAt(base + 3) == c0 && tokenAt(base + 6) == c0 && tokenAt(base + 9) == c0 &&
                    tokenAt(base + 4) == c1 && tokenAt(base + 7) == c1 && tokenAt(base + 10) == c1 &&
                    tokenAt(base + 5) == c2 && tokenAt(base + 8) == c2 && tokenAt(base + 11) == c2
                ) {
                    return true
                }
            }

            return false
        }

        internal fun planDenseMaskChunks(
            rowCounts: IntArray,
            colCounts: IntArray,
            width: Int,
            height: Int,
            hintIsVertical: Boolean
        ): List<DenseOcrChunkPlanner.DenseOcrChunk> = DenseOcrChunkPlanner.planDenseMaskChunks(
            rowCounts = rowCounts,
            colCounts = colCounts,
            width = width,
            height = height,
            hintIsVertical = hintIsVertical
        )

        internal fun writeInitialPastAttentionMask(
            visValid: LongArray,
            lVis: Int,
            outMask: LongArray
        ): Int {
            for (i in 0 until lVis) {
                outMask[i] = visValid[i]
            }
            outMask[lVis] = 1L
            return lVis + 1
        }
    }

    @Volatile
    private var onnxConfig: HayaiNaFlexProcessor.Config? = null

    @Volatile
    private var posEmbedTable: HayaiNaFlexProcessor.PosEmbeddingTable? = null

    private val sharedWorkspace = HayaiWorkspace()

    init {
        ScratchMemoryTrimRegistry.register(this)
    }

    override fun trimScratchMemory() {
        if (mutex.tryLock()) {
            try {
                sharedWorkspace.clear()
            } finally {
                mutex.unlock()
            }
        }
    }

    @Synchronized
    private fun ensureMetadataLoaded(): Pair<HayaiNaFlexProcessor.Config, HayaiNaFlexProcessor.PosEmbeddingTable> {
        val existingCfg = onnxConfig
        val existingPos = posEmbedTable
        if (existingCfg != null && existingPos != null) {
            return existingCfg to existingPos
        }

        val cfgStream = openModelSupportFile(CONFIG_ASSET_PATH, CONFIG_FILENAME)
            ?: throw IllegalStateException("Missing $CONFIG_FILENAME in assets or model storage")
        val cfg = cfgStream.bufferedReader(Charsets.UTF_8).use {
            HayaiNaFlexProcessor.parseConfigJson(it.readText())
        }

        val posStream = openModelSupportFile(POS_EMBED_ASSET_PATH, POS_EMBED_FILENAME)
            ?: throw IllegalStateException("Missing $POS_EMBED_FILENAME in assets or model storage")
        val pos = posStream.use {
            HayaiNaFlexProcessor.parsePosEmbeddingNpy(it.readBytes())
        }

        onnxConfig = cfg
        posEmbedTable = pos
        return cfg to pos
    }

    private fun openModelSupportFile(assetPath: String, filename: String) =
        runCatching { context.assets.open(assetPath) }.getOrNull()
            ?: File(context.filesDir, "models/$filename").takeIf { it.exists() }?.inputStream()
            ?: context.getExternalFilesDir("models")?.let { File(it, filename) }?.takeIf { it.exists() }?.inputStream()

    override suspend fun recognize(
        image: Bitmap,
        textRegions: List<Quadrilateral>,
        config: OcrConfig
    ): List<Quadrilateral> = withContext(Dispatchers.Default) {
        if (textRegions.isEmpty()) return@withContext emptyList()

        ensureModelsAvailable()

        tokenizer.ensureLoaded()
        val (meta, posTable) = ensureMetadataLoaded()

        mutex.withLock {
            val env = modelManager.ortEnvironment
            modelManager.acquireSession(OnnxModelManager.ModelType.HAYAI_OCR_PREFILL, useNnapi = false).use { prefillLease ->
                modelManager.acquireSession(OnnxModelManager.ModelType.HAYAI_OCR_DECODER, useNnapi = false).use { decoderLease ->
                    val prefillSession = prefillLease.session
                    val decoderSession = decoderLease.session

                    val outRegions = ArrayList<Quadrilateral>(textRegions.size)
                    val workspace = sharedWorkspace

                    for (region in textRegions) {
                        val crop = preProcessor.cropLine(image, region)
                        if (crop.width < 8 || crop.height < 8) {
                            outRegions.add(region.copy(text = "", prob = 0f))
                            if (crop !== image && !crop.isRecycled) crop.recycle()
                            continue
                        }

                        try {
                            val (recognizedText, colors) = decodeCrop(
                                crop = crop,
                                meta = meta,
                                posTable = posTable,
                                env = env,
                                prefillSession = prefillSession,
                                decoderSession = decoderSession,
                                workspace = workspace
                            )
                            outRegions.add(
                                region.copy(
                                    text = recognizedText,
                                    prob = 0.96f,
                                    fgColor = colors.fg,
                                    bgColor = colors.bg
                                )
                            )
                            Log.d(TAG, "   [Hayai-OCR] cropSize=${crop.width}x${crop.height} => \"$recognizedText\"")
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            Log.e(TAG, "❌ Hayai-OCR failed on crop: ${e.message}", e)
                            outRegions.add(region.copy(text = "", prob = 0f))
                        } finally {
                            if (crop !== image && !crop.isRecycled) crop.recycle()
                        }
                    }

                    outRegions
                }
            }
        }
    }

    override suspend fun recognizeBlocks(
        image: Bitmap,
        blocks: List<TextBlock>,
        config: OcrConfig
    ): List<TextBlock> = withContext(Dispatchers.Default) {
        if (blocks.isEmpty()) return@withContext emptyList()

        ensureModelsAvailable()

        tokenizer.ensureLoaded()
        val (meta, posTable) = ensureMetadataLoaded()

        mutex.withLock {
            roiMaskSegmenter.clearPageMaskCache(image)
            val env = modelManager.ortEnvironment
            modelManager.acquireSession(OnnxModelManager.ModelType.HAYAI_OCR_PREFILL, useNnapi = false).use { prefillLease ->
                modelManager.acquireSession(OnnxModelManager.ModelType.HAYAI_OCR_DECODER, useNnapi = false).use { decoderLease ->
                    val prefillSession = prefillLease.session
                    val decoderSession = decoderLease.session

                    val outBlocks = ArrayList<TextBlock>(blocks.size)
                    val workspace = sharedWorkspace

            for ((blockIdx, block) in blocks.withIndex()) {
                if (isExtremeDenseBlock(block)) {
                    Log.i(TAG, "   [Hayai-OCR Extreme Dense] Block has ${block.lines.size} lines -> decoding line-by-line")
                    outBlocks.add(
                        decodeBlockLineByLine(
                            image = image,
                            block = block,
                            meta = meta,
                            posTable = posTable,
                            env = env,
                            prefillSession = prefillSession,
                            decoderSession = decoderSession,
                            workspace = workspace
                        )
                    )
                    continue
                }

                val cropMeta = preProcessor.cropBlockWithMeta(image, block, blocks, excludeIndex = blockIdx)
                val crop = cropMeta.bitmap
                if (crop.width < 8 || crop.height < 8) {
                    outBlocks.add(block.copy(text = ""))
                    if (crop !== image && !crop.isRecycled) crop.recycle()
                    continue
                }

                try {
                    val denseMerged = if (block.lines.size < 5) {
                        val cacheRect = if (cropMeta.isMaskCacheEligible && cropMeta.cropRectInPage != null) {
                            val r = cropMeta.cropRectInPage
                            org.opencv.core.Rect(r.left, r.top, r.width, r.height)
                        } else {
                            null
                        }
                        tryDecodeDenseSingleBlock(
                            crop = crop,
                            pageBitmap = image,
                            cropRectInPage = cacheRect,
                            hintIsVertical = block.isVertical,
                            meta = meta,
                            posTable = posTable,
                            env = env,
                            prefillSession = prefillSession,
                            decoderSession = decoderSession,
                            workspace = workspace
                        )
                    } else {
                        null
                    }

                    val (recognizedText, colors) = denseMerged ?: decodeCrop(
                        crop = crop,
                        meta = meta,
                        posTable = posTable,
                        env = env,
                        prefillSession = prefillSession,
                        decoderSession = decoderSession,
                        workspace = workspace
                    )
                    Log.i(TAG, "   [Hayai-OCR Bubble] size=${crop.width}x${crop.height}, lines=${block.lines.size} => \"$recognizedText\"")

                    if (TextPostProcessor.isDotsOnlyOrEmpty(recognizedText) && block.lines.size >= 2) {
                        Log.w(TAG, "   [Hayai-OCR Bubble] dots-only \"$recognizedText\" -> retry line-by-line")
                        if (crop !== image && !crop.isRecycled) crop.recycle()
                        val retried = decodeBlockLineByLine(
                            image = image,
                            block = block,
                            meta = meta,
                            posTable = posTable,
                            env = env,
                            prefillSession = prefillSession,
                            decoderSession = decoderSession,
                            workspace = workspace,
                            dropDotsLines = true
                        )
                        outBlocks.add(
                            if (TextPostProcessor.isDotsOnlyOrEmpty(retried.text)) {
                                block.copy(text = "")
                            } else {
                                retried
                            }
                        )
                        continue
                    }

                    val updatedLines = block.lines.map { line ->
                        line.copy(fgColor = colors.fg, bgColor = colors.bg)
                    }
                    outBlocks.add(
                        block.copy(
                            text = recognizedText,
                            fgColor = colors.fg,
                            bgColor = colors.bg,
                            lines = updatedLines
                        )
                    )
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.e(TAG, "❌ Hayai-OCR failed on bubble crop: ${e.message}", e)
                    outBlocks.add(block.copy(text = ""))
                } finally {
                    if (crop !== image && !crop.isRecycled) crop.recycle()
                }
            }

            outBlocks
                }
            }
        }
    }

    private fun ensureModelsAvailable() {
        check(areModelsAvailable()) {
            "Hayai OCR INT8 models (hayai_prefill_int8.onnx / hayai_decode_int8.onnx) are missing"
        }
    }

    private fun areModelsAvailable(): Boolean {
        return modelManager.isModelAvailable(OnnxModelManager.ModelType.HAYAI_OCR_PREFILL) &&
            modelManager.isModelAvailable(OnnxModelManager.ModelType.HAYAI_OCR_DECODER)
    }

    private suspend fun tryDecodeDenseSingleBlock(
        crop: Bitmap,
        pageBitmap: Bitmap,
        cropRectInPage: org.opencv.core.Rect?,
        hintIsVertical: Boolean,
        meta: HayaiNaFlexProcessor.Config,
        posTable: HayaiNaFlexProcessor.PosEmbeddingTable,
        env: OrtEnvironment,
        prefillSession: OrtSession,
        decoderSession: OrtSession,
        workspace: HayaiWorkspace
    ): Pair<String, TextColor>? {
        val area = crop.width.toLong() * crop.height.toLong()
        if (area < DENSE_SPLIT_MIN_CROP_AREA || min(crop.width, crop.height) < DENSE_SPLIT_MIN_SHORT_SIDE) {
            return null
        }

        val maskMat = roiMaskSegmenter.segmentBitmapMask(
            bitmap = crop,
            pageBitmap = pageBitmap,
            cropRectInPage = cropRectInPage
        ) ?: return null
        OpenCvInitializer.ensureLoaded()
        val rowSumMat = Mat()
        val colSumMat = Mat()
        val chunks = try {
            Core.reduce(maskMat, rowSumMat, 1, Core.REDUCE_SUM, CvType.CV_32SC1)
            Core.reduce(maskMat, colSumMat, 0, Core.REDUCE_SUM, CvType.CV_32SC1)
            val rawRows = IntArray(crop.height)
            val rawCols = IntArray(crop.width)
            rowSumMat.get(0, 0, rawRows)
            colSumMat.get(0, 0, rawCols)
            for (i in rawRows.indices) rawRows[i] /= 255
            for (i in rawCols.indices) rawCols[i] /= 255

            planDenseMaskChunks(
                rowCounts = rawRows,
                colCounts = rawCols,
                width = crop.width,
                height = crop.height,
                hintIsVertical = hintIsVertical
            )
        } finally {
            rowSumMat.release()
            colSumMat.release()
            maskMat.release()
        }

        if (chunks.size < 2) return null

        val chunkTexts = ArrayList<String>(chunks.size)
        var firstValidColors: TextColor? = null
        var effectiveVertical = hintIsVertical

        for (chunk in chunks) {
            currentCoroutineContext().ensureActive()
            if (chunk.width < 8 || chunk.height < 8) continue
            effectiveVertical = chunk.isVertical
            val subBmp = Bitmap.createBitmap(crop, chunk.left, chunk.top, chunk.width, chunk.height)
            try {
                val (txt, colors) = decodeCrop(
                    crop = subBmp,
                    meta = meta,
                    posTable = posTable,
                    env = env,
                    prefillSession = prefillSession,
                    decoderSession = decoderSession,
                    workspace = workspace,
                    minMaxPatches = DENSE_CHUNK_MAX_PATCHES,
                    extractColors = (firstValidColors == null)
                )
                if (firstValidColors == null) firstValidColors = colors
                val trimmed = txt.trim()
                if (trimmed.isNotEmpty() && !TextPostProcessor.isDotsOnlyOrEmpty(trimmed)) {
                    chunkTexts.add(trimmed)
                }
            } finally {
                if (subBmp !== crop && !subBmp.isRecycled) subBmp.recycle()
            }
        }

        if (chunkTexts.isEmpty()) return null
        val joined = mergeOverlappingLines(chunkTexts, effectiveVertical)
        val colors = firstValidColors ?: colorExtractor.extractColorsFromBitmap(crop)
        return Pair(joined, colors)
    }

    private suspend fun decodeBlockLineByLine(
        image: Bitmap,
        block: TextBlock,
        meta: HayaiNaFlexProcessor.Config,
        posTable: HayaiNaFlexProcessor.PosEmbeddingTable,
        env: OrtEnvironment,
        prefillSession: OrtSession,
        decoderSession: OrtSession,
        workspace: HayaiWorkspace,
        dropDotsLines: Boolean = false
    ): TextBlock {
        val updatedLines = ArrayList<Quadrilateral>(block.lines.size)
        val lineTexts = ArrayList<String>(block.lines.size)
        var blockColors: TextColor? = null

        for (line in block.lines) {
            val lineCrop = preProcessor.cropLine(image, line)
            if (lineCrop.width < 8 || lineCrop.height < 8) {
                updatedLines.add(line.copy(text = "", prob = 0f))
                if (lineCrop !== image && !lineCrop.isRecycled) lineCrop.recycle()
                continue
            }

            try {
                val (lineText, lineColors) = decodeCrop(
                    crop = lineCrop,
                    meta = meta,
                    posTable = posTable,
                    env = env,
                    prefillSession = prefillSession,
                    decoderSession = decoderSession,
                    workspace = workspace
                )
                if (blockColors == null) blockColors = lineColors
                updatedLines.add(
                    line.copy(
                        text = lineText,
                        prob = 0.96f,
                        fgColor = lineColors.fg,
                        bgColor = lineColors.bg
                    )
                )
                val trimmed = lineText.trim()
                if (trimmed.isNotEmpty() && (!dropDotsLines || !TextPostProcessor.isDotsOnlyOrEmpty(trimmed))) {
                    lineTexts.add(trimmed)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "❌ Hayai-OCR failed on line crop: ${e.message}", e)
                updatedLines.add(line.copy(text = "", prob = 0f))
            } finally {
                if (lineCrop !== image && !lineCrop.isRecycled) lineCrop.recycle()
            }
        }

        val joined = mergeOverlappingLines(lineTexts, block.isVertical)
        val finalColors = blockColors ?: TextColor(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255))
        val harmonizedLines = updatedLines.map { l ->
            l.copy(fgColor = finalColors.fg, bgColor = finalColors.bg)
        }
        return block.copy(
            text = joined,
            fgColor = finalColors.fg,
            bgColor = finalColors.bg,
            lines = harmonizedLines
        )
    }

    private suspend fun decodeCrop(
        crop: Bitmap,
        meta: HayaiNaFlexProcessor.Config,
        posTable: HayaiNaFlexProcessor.PosEmbeddingTable,
        env: OrtEnvironment,
        prefillSession: OrtSession,
        decoderSession: OrtSession,
        workspace: HayaiWorkspace,
        minMaxPatches: Int = 0,
        extractColors: Boolean = true
    ): Pair<String, TextColor> {
        val patchSel = HayaiNaFlexProcessor.selectBestMaxPatches(
            height = crop.height,
            width = crop.width,
            patchSize = meta.patchSize,
            minPatches = meta.minPatches,
            maxScale = meta.maxScale
        )
        val effectiveMaxPatches = max(patchSel.maxPatches, minMaxPatches)
        val target = HayaiNaFlexProcessor.naflexTargetSize(
            height = crop.height,
            width = crop.width,
            maxPatches = effectiveMaxPatches,
            patchSize = meta.patchSize,
            minPatches = meta.minPatches,
            maxScale = meta.maxScale
        )

        val nh = target.nPatchesH
        val nw = target.nPatchesW
        val mult = max(1, meta.padToMultipleOf)
        val nKeep = max(mult, ((nh * nw + mult - 1) / mult) * mult)
        val patchDim = meta.patchSize * meta.patchSize * 3
        val totalPatchFloats = nKeep * patchDim

        val cropSameAsTarget = (crop.width == target.targetWidth && crop.height == target.targetHeight)
        val scaledPixels = workspace.ensureScaledPixels(target.targetWidth * target.targetHeight)
        if (cropSameAsTarget) {
            crop.getPixels(scaledPixels, 0, target.targetWidth, 0, 0, target.targetWidth, target.targetHeight)
        } else {
            val scaledBmp = Bitmap.createScaledBitmap(crop, target.targetWidth, target.targetHeight, true)
            try {
                scaledBmp.getPixels(scaledPixels, 0, target.targetWidth, 0, 0, target.targetWidth, target.targetHeight)
            } finally {
                if (scaledBmp !== crop && !scaledBmp.isRecycled) {
                    scaledBmp.recycle()
                }
            }
        }

        val pixelValuesArr = workspace.ensurePixelValuesArray(totalPatchFloats)
        HayaiNaFlexProcessor.patchifyNormalizedRgb(
            argbPixels = scaledPixels,
            width = target.targetWidth,
            height = target.targetHeight,
            patchSize = meta.patchSize,
            nh = nh,
            nw = nw,
            nKeep = nKeep,
            outPatches = pixelValuesArr
        )
        val pixelValuesBuf = workspace.ensurePixelValuesBuffer(totalPatchFloats)
        pixelValuesBuf.clear()
        pixelValuesBuf.put(pixelValuesArr, 0, totalPatchFloats)
        pixelValuesBuf.flip()

        val validPosFloats = nh * nw * posTable.dim
        val posEmbedsFloats = nKeep * posTable.dim
        val posEmbedsArr = workspace.ensurePosEmbedCache(posTable).getOrCompute(nh, nw)
        val posEmbedsBuf = workspace.ensurePosEmbedsBuffer(posEmbedsFloats)
        posEmbedsBuf.clear()
        posEmbedsBuf.put(posEmbedsArr, 0, validPosFloats)
        for (padIdx in validPosFloats until posEmbedsFloats) {
            posEmbedsBuf.put(0f)
        }
        posEmbedsBuf.flip()

        val lVis = ((nh + 1) / 2) * ((nw + 1) / 2)
        val spatialShapesBuf = workspace.spatialShapesBuffer.apply {
            clear()
            put(nh.toLong())
            put(nw.toLong())
            flip()
        }
        val bosIdsBuf = workspace.bosIdsBuffer.apply {
            clear()
            put(meta.bosTokenId)
            flip()
        }
        val lVisArangeBuf = workspace.ensureLVisArangeBuffer(lVis).apply {
            clear()
            for (i in 0 until lVis) put(i.toLong())
            flip()
        }

        var pvTensor: OnnxTensor? = null
        var peTensor: OnnxTensor? = null
        var ssTensor: OnnxTensor? = null
        var bosTensor: OnnxTensor? = null
        var lVisTensor: OnnxTensor? = null
        var activeCacheResult: OrtSession.Result? = null

        try {
            pvTensor = OnnxTensor.createTensor(env, pixelValuesBuf, longArrayOf(1L, nKeep.toLong(), patchDim.toLong()))
            peTensor = OnnxTensor.createTensor(env, posEmbedsBuf, longArrayOf(1L, nKeep.toLong(), posTable.dim.toLong()))
            ssTensor = OnnxTensor.createTensor(env, spatialShapesBuf, longArrayOf(1L, 2L))
            bosTensor = OnnxTensor.createTensor(env, bosIdsBuf, longArrayOf(1L, 1L))
            lVisTensor = OnnxTensor.createTensor(env, lVisArangeBuf, longArrayOf(lVis.toLong()))

            activeCacheResult = prefillSession.run(
                mapOf(
                    "pixel_values" to pvTensor,
                    "pos_embeds" to peTensor,
                    "spatial_shapes" to ssTensor,
                    "bos_ids" to bosTensor,
                    "l_vis_arange" to lVisTensor
                )
            )
        } finally {
            pvTensor?.close()
            peTensor?.close()
            ssTensor?.close()
            bosTensor?.close()
            lVisTensor?.close()
        }

        val generatedTokenIds = ArrayList<Long>(32)
        try {
            val prefillRes = activeCacheResult!!
            val firstLogitsTensor = prefillRes.get(0) as OnnxTensor
            val vocabSize = firstLogitsTensor.info.shape.last().toInt()
            val logitsRow = workspace.ensureLogitsRow(vocabSize)
            firstLogitsTensor.floatBuffer.apply {
                position(0)
                get(logitsRow, 0, vocabSize)
            }
            var currentTokenId = findArgMaxTokenId(logitsRow, vocabSize)

            if (currentTokenId != meta.eosTokenId && currentTokenId != meta.padTokenId) {
                generatedTokenIds.add(currentTokenId)

                val visValidTensor = prefillRes.get(3) as OnnxTensor
                val visValidScratch = workspace.ensureVisValidScratch(lVis)
                visValidTensor.longBuffer.apply {
                    position(0)
                    get(visValidScratch, 0, lVis)
                }

                val pastMaskArr = workspace.ensurePastMaskArray(lVis + MAX_GENERATION_LENGTH)
                var pastLen = writeInitialPastAttentionMask(visValidScratch, lVis, pastMaskArr)

                for (step in 1 until MAX_GENERATION_LENGTH) {
                    currentCoroutineContext().ensureActive()

                    val inputIdBuf = workspace.inputIdBuffer.apply {
                        clear()
                        put(currentTokenId)
                        flip()
                    }
                    val posIdBuf = workspace.positionIdBuffer.apply {
                        clear()
                        put(step.toLong())
                        flip()
                    }
                    val pastMaskBuf = workspace.ensurePastMaskBuffer(pastLen).apply {
                        clear()
                        put(pastMaskArr, 0, pastLen)
                        flip()
                    }

                    var inputIdTensor: OnnxTensor? = null
                    var pastMaskTensor: OnnxTensor? = null
                    var posIdTensor: OnnxTensor? = null
                    var nextResult: OrtSession.Result? = null

                    try {
                        inputIdTensor = OnnxTensor.createTensor(env, inputIdBuf, longArrayOf(1L, 1L))
                        pastMaskTensor = OnnxTensor.createTensor(env, pastMaskBuf, longArrayOf(1L, pastLen.toLong()))
                        posIdTensor = OnnxTensor.createTensor(env, posIdBuf, longArrayOf(1L))

                        val kCacheIn = activeCacheResult!!.get(1) as OnnxTensor
                        val vCacheIn = activeCacheResult!!.get(2) as OnnxTensor

                        nextResult = decoderSession.run(
                            mapOf(
                                "input_ids" to inputIdTensor,
                                "past_attention_mask" to pastMaskTensor,
                                "position_id" to posIdTensor,
                                "k_cache_in" to kCacheIn,
                                "v_cache_in" to vCacheIn
                            )
                        )

                        // Swap cache holder immediately and release previous step's KV native memory
                        val prevResult = activeCacheResult
                        activeCacheResult = nextResult
                        nextResult = null
                        prevResult?.close()

                        val logitsTensor = activeCacheResult!!.get(0) as OnnxTensor
                        val stepVocab = logitsTensor.info.shape.last().toInt()
                        val stepLogits = workspace.ensureLogitsRow(stepVocab)
                        logitsTensor.floatBuffer.apply {
                            position(0)
                            get(stepLogits, 0, stepVocab)
                        }
                        val nextTokenId = findArgMaxTokenId(stepLogits, stepVocab)

                        if (nextTokenId == meta.eosTokenId || nextTokenId == meta.padTokenId) {
                            break
                        }

                        val isPunct = tokenizer.isPunctuationToken(
                            tokenId = nextTokenId,
                            bosTokenId = meta.bosTokenId,
                            eosTokenId = meta.eosTokenId,
                            padTokenId = meta.padTokenId
                        )
                        if (hasRepetitiveTokenLoop(generatedTokenIds, nextTokenId, isPunct)) {
                            Log.w(TAG, "   [Hayai-OCR Early Stopping] Repetitive loop at step $step (token=$nextTokenId)")
                            break
                        }

                        generatedTokenIds.add(nextTokenId)
                        pastMaskArr[pastLen++] = 1L
                        currentTokenId = nextTokenId
                    } finally {
                        inputIdTensor?.close()
                        pastMaskTensor?.close()
                        posIdTensor?.close()
                        nextResult?.close()
                    }
                }
            }

            val recognizedText = tokenizer.decode(
                tokenIds = generatedTokenIds,
                bosTokenId = meta.bosTokenId,
                eosTokenId = meta.eosTokenId,
                padTokenId = meta.padTokenId
            )
            val colors = when {
                !extractColors -> DEFAULT_COLORS
                cropSameAsTarget -> colorExtractor.extractColorsFromArgbPixels(
                    scaledPixels,
                    target.targetWidth * target.targetHeight
                )
                else -> colorExtractor.extractColorsFromBitmap(crop)
            }
            return Pair(recognizedText, colors)
        } finally {
            activeCacheResult?.close()
        }
    }
}
