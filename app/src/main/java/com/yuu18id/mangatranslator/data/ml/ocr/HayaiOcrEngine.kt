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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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
        private const val MAX_CHUNK_PIXEL_BUDGET = 26_000
        private const val MAX_CHUNKS_PER_BLOCK = 8
        private const val VALLEY_OVERLAP_PX = 2
        private const val VALLEY_DIP_RATIO = 0.72f
        private const val MIN_PACKED_VALLEY_SPACING_PX = 16
        private const val MIN_PACKED_EDGE_MARGIN_PX = 14
        private const val VALLEY_FLANK_WINDOW_PX = 30
        private const val MIN_BAND_THICKNESS_FOR_SPLIT_PX = 12
        private const val MIN_AXIS_ASPECT_FOR_SPLIT = 1.6f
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

        internal data class ProjectionBand(val start: Int, val end: Int) {
            val length: Int get() = end - start + 1
        }

        internal data class DenseOcrChunk(
            val left: Int,
            val top: Int,
            val right: Int,
            val bottom: Int,
            val isVertical: Boolean
        ) {
            val width: Int get() = right - left
            val height: Int get() = bottom - top
        }

        internal fun findProjectionBands(
            counts: IntArray,
            crossSpan: Int,
            minGapPx: Int = 3,
            minBandThicknessPx: Int = 6
        ): List<ProjectionBand> {
            if (counts.isEmpty() || crossSpan <= 0) return emptyList()
            val peak = counts.maxOrNull() ?: 0
            if (peak <= 0) return emptyList()

            // Peak-relative floor prevents stray furigana / punctuation / CG noise bridges (2-6% of line density)
            // from merging adjacent lines into a single unsplit giant band.
            val threshold = max(2, max(crossSpan / 200, (peak * 0.06f).roundToInt()))
            val rawBands = mutableListOf<ProjectionBand>()
            var runStart = -1
            for (i in counts.indices) {
                if (counts[i] >= threshold) {
                    if (runStart < 0) runStart = i
                } else if (runStart >= 0) {
                    rawBands.add(ProjectionBand(runStart, i - 1))
                    runStart = -1
                }
            }
            if (runStart >= 0) {
                rawBands.add(ProjectionBand(runStart, counts.lastIndex))
            }
            if (rawBands.isEmpty()) return emptyList()

            val merged = mutableListOf<ProjectionBand>()
            var cur = rawBands[0]
            for (i in 1 until rawBands.size) {
                val next = rawBands[i]
                val gap = next.start - cur.end - 1
                if (gap <= minGapPx) {
                    cur = ProjectionBand(cur.start, next.end)
                } else {
                    if (cur.length >= minBandThicknessPx) merged.add(cur)
                    cur = next
                }
            }
            if (cur.length >= minBandThicknessPx) merged.add(cur)
            return merged
        }

        private fun smoothProjection121(counts: IntArray, start: Int, end: Int): FloatArray {
            val span = end - start
            val smoothed = FloatArray(span)
            for (i in 0 until span) {
                val idx = start + i
                val left = if (idx > start) counts[idx - 1].toFloat() else counts[idx].toFloat()
                val mid = counts[idx].toFloat()
                val right = if (idx + 1 < end) counts[idx + 1].toFloat() else counts[idx].toFloat()
                smoothed[i] = (left + 2f * mid + right) * 0.25f
            }
            return smoothed
        }

        /**
         * Finds local-minimum valley cut coordinates inside a dense band where touching outlines
         * or noise prevent foreground counts from dropping near zero. Returns sorted cut offsets.
         */
        internal fun findPackedValleyCuts(
            counts: IntArray,
            start: Int,
            end: Int,
            crossSpan: Int
        ): List<Int> {
            val span = end - start
            val minSpan = max(56, MIN_PACKED_EDGE_MARGIN_PX * 2 + MIN_PACKED_VALLEY_SPACING_PX)
            if (span < minSpan || crossSpan <= 0) return emptyList()

            val smoothed = smoothProjection121(counts, start, end)
            val searchStart = MIN_PACKED_EDGE_MARGIN_PX
            val searchEnd = span - MIN_PACKED_EDGE_MARGIN_PX
            val minFlankPeak = max(6f, crossSpan * 0.16f)
            val minTroughDepth = max(6f, crossSpan * 0.08f)

            data class ValleyCandidate(val splitIdx: Int, val ratio: Float)
            val candidates = ArrayList<ValleyCandidate>()

            var i = searchStart
            while (i <= searchEnd) {
                val valI = smoothed[i]
                var j = i
                while (j + 1 < span && kotlin.math.abs(smoothed[j + 1] - valI) <= 0.05f) {
                    j++
                }
                val mid = (i + j) / 2
                val isStrictMinimum = mid in searchStart..searchEnd &&
                    i > 0 && valI < smoothed[i - 1] &&
                    j + 1 < span && valI < smoothed[j + 1]

                if (isStrictMinimum) {
                    val leftLo = max(0, mid - VALLEY_FLANK_WINDOW_PX)
                    val leftHi = max(leftLo + 1, mid - 3)
                    var leftPeak = 0f
                    for (k in leftLo until leftHi) leftPeak = max(leftPeak, smoothed[k])

                    val rightLo = min(span - 1, mid + 3)
                    val rightHi = min(span, mid + VALLEY_FLANK_WINDOW_PX + 1)
                    var rightPeak = 0f
                    for (k in rightLo until rightHi) rightPeak = max(rightPeak, smoothed[k])

                    val flankMin = min(leftPeak, rightPeak)
                    if (flankMin >= minFlankPeak) {
                        val ratio = valI / flankMin
                        val depth = flankMin - valI
                        if (ratio <= VALLEY_DIP_RATIO && depth >= minTroughDepth) {
                            candidates.add(ValleyCandidate(start + mid, ratio))
                        }
                    }
                }
                i = j + 1
            }

            if (candidates.isEmpty()) return emptyList()
            candidates.sortBy { it.ratio }

            val selected = ArrayList<Int>(candidates.size)
            for (cand in candidates) {
                if (selected.all { kotlin.math.abs(cand.splitIdx - it) >= MIN_PACKED_VALLEY_SPACING_PX }) {
                    selected.add(cand.splitIdx)
                }
            }
            selected.sort()
            return selected
        }

        private fun expandOversizedBands(
            bands: List<ProjectionBand>,
            counts: IntArray,
            activeOrthoSpan: Int
        ): List<ProjectionBand> {
            val out = ArrayList<ProjectionBand>(bands.size)
            for (band in bands) {
                val area = band.length.toLong() * activeOrthoSpan.toLong()
                if (area > MAX_CHUNK_PIXEL_BUDGET) {
                    val cuts = findPackedValleyCuts(counts, band.start, band.end + 1, activeOrthoSpan)
                    if (cuts.isNotEmpty()) {
                        var cursor = band.start
                        for (cut in cuts) {
                            val subEnd = cut - 1
                            if (subEnd - cursor + 1 >= MIN_BAND_THICKNESS_FOR_SPLIT_PX) {
                                out.add(ProjectionBand(cursor, subEnd))
                            }
                            cursor = cut
                        }
                        if (band.end - cursor + 1 >= MIN_BAND_THICKNESS_FOR_SPLIT_PX) {
                            out.add(ProjectionBand(cursor, band.end))
                        }
                        continue
                    }
                }
                out.add(band)
            }
            return out
        }

        private fun activeSpanFromBands(bands: List<ProjectionBand>, fullDim: Int): Int {
            if (bands.isEmpty()) return fullDim
            return max(1, bands.last().end - bands.first().start + 1)
        }

        private fun medianBandThickness(bands: List<ProjectionBand>): Float {
            if (bands.isEmpty()) return 0f
            val lengths = bands.map { it.length }.sorted()
            return lengths[lengths.size / 2].toFloat()
        }

        private fun groupBandsIntoChunks(
            bands: List<ProjectionBand>,
            width: Int,
            height: Int,
            isVertical: Boolean
        ): List<DenseOcrChunk> {
            val splitDim = if (isVertical) width else height
            val orthoDim = if (isVertical) height else width

            val groups = ArrayList<IntRange>()
            var gStart = 0
            while (gStart < bands.size) {
                var gEnd = gStart
                val remainingChunksAllowed = MAX_CHUNKS_PER_BLOCK - groups.size
                val remainingBands = bands.size - gStart
                val maxBandsHere = if (remainingChunksAllowed <= 1) {
                    remainingBands
                } else {
                    max(2, (remainingBands + remainingChunksAllowed - 1) / remainingChunksAllowed)
                }

                while (gEnd + 1 < bands.size && (gEnd - gStart + 1) < maxBandsHere) {
                    val candidateSpan = bands[gEnd + 1].end - bands[gStart].start + 1
                    val candidateArea = candidateSpan.toLong() * orthoDim.toLong()
                    if (candidateArea > MAX_CHUNK_PIXEL_BUDGET && (gEnd - gStart + 1) >= 1) {
                        break
                    }
                    gEnd++
                }
                groups.add(gStart..gEnd)
                gStart = gEnd + 1
            }

            if (groups.size <= 1) return emptyList()

            val orderedGroups = if (isVertical) groups.reversed() else groups
            return orderedGroups.map { range ->
                val bandStart = bands[range.first].start
                val bandEnd = bands[range.last].end

                val prevBandEnd = if (range.first > 0) bands[range.first - 1].end else -1
                val nextBandStart = if (range.last + 1 < bands.size) bands[range.last + 1].start else -1

                val padStart = if (prevBandEnd >= 0) {
                    val gapMid = (prevBandEnd + 1 + bandStart) / 2
                    val minAllowedStart = max(0, gapMid - VALLEY_OVERLAP_PX)
                    min(12, max(0, bandStart - minAllowedStart))
                } else {
                    min(16, bandStart)
                }
                val padEnd = if (nextBandStart >= 0) {
                    val gapMid = (bandEnd + 1 + nextBandStart) / 2
                    val maxAllowedEnd = min(splitDim, gapMid + VALLEY_OVERLAP_PX)
                    min(12, max(0, maxAllowedEnd - (bandEnd + 1)))
                } else {
                    min(16, splitDim - 1 - bandEnd)
                }

                val s = (bandStart - padStart).coerceIn(0, splitDim - 1)
                val e = (bandEnd + 1 + padEnd).coerceIn(s + 1, splitDim)
                if (isVertical) {
                    DenseOcrChunk(left = s, top = 0, right = e, bottom = height, isVertical = true)
                } else {
                    DenseOcrChunk(left = 0, top = s, right = width, bottom = e, isVertical = false)
                }
            }
        }

        /**
         * Plans valley-aligned sub-crops for dense single-block detections (e.g. multi-column CG
         * blocks or multi-line captions) so each chunk stays high-resolution for Hayai without
         * clipping glyphs along packed column gutters.
         */
        internal fun planDenseMaskChunks(
            rowCounts: IntArray,
            colCounts: IntArray,
            width: Int,
            height: Int,
            hintIsVertical: Boolean
        ): List<DenseOcrChunk> {
            if (width < 16 || height < 16) return emptyList()
            val hGapBands = findProjectionBands(rowCounts, crossSpan = width)
            val vGapBands = findProjectionBands(colCounts, crossSpan = height)
            if (hGapBands.isEmpty() && vGapBands.isEmpty()) return emptyList()

            val activeW = activeSpanFromBands(vGapBands, width)
            val activeH = activeSpanFromBands(hGapBands, height)
            if (activeW.toLong() * activeH.toLong() <= MAX_CHUNK_PIXEL_BUDGET) {
                return emptyList()
            }

            val hBands = if (hGapBands.isNotEmpty()) expandOversizedBands(hGapBands, rowCounts, activeW) else emptyList()
            val vBands = if (vGapBands.isNotEmpty()) expandOversizedBands(vGapBands, colCounts, activeH) else emptyList()

            // Verify each split yields genuine elongated lines/columns rather than slicing a single column of square glyphs
            val hElongation = if (hBands.size >= 2) activeW / medianBandThickness(hBands).coerceAtLeast(1f) else 0f
            val vElongation = if (vBands.size >= 2) activeH / medianBandThickness(vBands).coerceAtLeast(1f) else 0f
            val minHElongation = if (hintIsVertical) 2.2f else MIN_AXIS_ASPECT_FOR_SPLIT
            val minVElongation = if (hintIsVertical) MIN_AXIS_ASPECT_FOR_SPLIT else 2.2f
            val hValid = hElongation >= minHElongation
            val vValid = vElongation >= minVElongation
            if (!hValid && !vValid) return emptyList()

            val useVertical = when {
                vValid && !hValid -> true
                hValid && !vValid -> false
                kotlin.math.abs(vElongation - hElongation) >= 0.4f -> vElongation > hElongation
                vBands.size != hBands.size -> vBands.size > hBands.size
                else -> hintIsVertical
            }

            return groupBandsIntoChunks(
                bands = if (useVertical) vBands else hBands,
                width = width,
                height = height,
                isVertical = useVertical
            )
        }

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

    private class HayaiWorkspace {
        private var scaledPixels: IntArray = IntArray(0)
        private var pixelValuesArr: FloatArray = FloatArray(0)
        private var pixelValuesBuf: FloatBuffer? = null
        private var posEmbedsBuf: FloatBuffer? = null
        private var posEmbedCache: HayaiNaFlexProcessor.PosEmbeddingCache? = null
        private var cachedPosTableRef: HayaiNaFlexProcessor.PosEmbeddingTable? = null
        private var lVisArangeBuf: LongBuffer? = null
        private var visValidScratch: LongArray = LongArray(0)
        private var pastMaskArr: LongArray = LongArray(0)
        private var pastMaskBuf: LongBuffer? = null
        private var logitsRow: FloatArray? = null

        fun ensurePosEmbedCache(table: HayaiNaFlexProcessor.PosEmbeddingTable): HayaiNaFlexProcessor.PosEmbeddingCache {
            val existing = posEmbedCache
            if (existing != null && cachedPosTableRef === table) return existing
            return HayaiNaFlexProcessor.PosEmbeddingCache(table).also {
                posEmbedCache = it
                cachedPosTableRef = table
            }
        }

        val spatialShapesBuffer: LongBuffer = ByteBuffer.allocateDirect(2 * 8)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()

        val bosIdsBuffer: LongBuffer = ByteBuffer.allocateDirect(8)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()

        val inputIdBuffer: LongBuffer = ByteBuffer.allocateDirect(8)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()

        val positionIdBuffer: LongBuffer = ByteBuffer.allocateDirect(8)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()

        fun ensureScaledPixels(size: Int): IntArray {
            if (scaledPixels.size >= size) return scaledPixels
            return IntArray(size).also { scaledPixels = it }
        }

        fun ensurePixelValuesArray(size: Int): FloatArray {
            if (pixelValuesArr.size >= size) return pixelValuesArr
            return FloatArray(size).also { pixelValuesArr = it }
        }

        fun ensurePixelValuesBuffer(size: Int): FloatBuffer {
            val existing = pixelValuesBuf
            if (existing != null && existing.capacity() >= size) return existing
            return ByteBuffer.allocateDirect(size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .also { pixelValuesBuf = it }
        }

        fun ensurePosEmbedsBuffer(size: Int): FloatBuffer {
            val existing = posEmbedsBuf
            if (existing != null && existing.capacity() >= size) return existing
            return ByteBuffer.allocateDirect(size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .also { posEmbedsBuf = it }
        }

        fun ensureLVisArangeBuffer(size: Int): LongBuffer {
            val existing = lVisArangeBuf
            if (existing != null && existing.capacity() >= size) return existing
            return ByteBuffer.allocateDirect(size * 8)
                .order(ByteOrder.nativeOrder())
                .asLongBuffer()
                .also { lVisArangeBuf = it }
        }

        fun ensureVisValidScratch(size: Int): LongArray {
            if (visValidScratch.size >= size) return visValidScratch
            return LongArray(size).also { visValidScratch = it }
        }

        fun ensurePastMaskArray(size: Int): LongArray {
            if (pastMaskArr.size >= size) return pastMaskArr
            return LongArray(size).also { pastMaskArr = it }
        }

        fun ensurePastMaskBuffer(size: Int): LongBuffer {
            val existing = pastMaskBuf
            if (existing != null && existing.capacity() >= size) return existing
            return ByteBuffer.allocateDirect(size * 8)
                .order(ByteOrder.nativeOrder())
                .asLongBuffer()
                .also { pastMaskBuf = it }
        }

        fun ensureLogitsRow(vocabSize: Int): FloatArray {
            val existing = logitsRow
            if (existing != null && existing.size >= vocabSize) return existing
            return FloatArray(vocabSize).also { logitsRow = it }
        }

        fun clear() {
            scaledPixels = IntArray(0)
            pixelValuesArr = FloatArray(0)
            pixelValuesBuf = null
            posEmbedsBuf = null
            posEmbedCache = null
            cachedPosTableRef = null
            lVisArangeBuf = null
            visValidScratch = LongArray(0)
            pastMaskArr = LongArray(0)
            pastMaskBuf = null
            logitsRow = null
        }
    }
}
