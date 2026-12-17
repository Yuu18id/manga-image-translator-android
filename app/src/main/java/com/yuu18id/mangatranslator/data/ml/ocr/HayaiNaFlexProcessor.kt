package com.yuu18id.mangatranslator.data.ml.ocr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-JVM NaFlex preprocessing utilities for Hayai OCR v2.7 Supernova ONNX:
 * - Adaptive patch tier selection (`{128, 192, 256, 384}`) and target size binary search
 * - NumPy `.npy` parser for `hayai_pos_embedding.npy`
 * - Antialiased 2D bilinear interpolation of SigLIP2 NaFlex position embeddings
 * - RGB patchification and normalization `(pixel / 127.5f) - 1.0f`
 */
object HayaiNaFlexProcessor {

    data class Config(
        val bosTokenId: Long = 16001L,
        val eosTokenId: Long = 16002L,
        val padTokenId: Long = 16000L,
        val patchSize: Int = 16,
        val minPatches: Int = 64,
        val maxScale: Float = 4.0f,
        val padToMultipleOf: Int = 8
    )

    data class TargetSize(
        val targetHeight: Int,
        val targetWidth: Int,
        val nPatchesH: Int,
        val nPatchesW: Int
    ) {
        val nPatches: Int get() = nPatchesH * nPatchesW
    }

    data class PatchSelection(
        val maxPatches: Int,
        val nPatches: Int,
        val mVisTokens: Int
    )

    data class PosEmbeddingTable(
        val posSide: Int,
        val dim: Int,
        val weights: FloatArray
    )

    private val AUTO_PATCH_TIERS = intArrayOf(128, 192, 256, 384)
    private val SHAPE_REGEX = Regex("'shape'\\s*:\\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*\\)")
    private val NORM_RGB_LUT = FloatArray(256) { it * (2.0f / 255.0f) - 1.0f }

    class PosEmbeddingCache(
        private val table: PosEmbeddingTable,
        private val maxEntries: Int = 24
    ) {
        private val cache = object : LinkedHashMap<Int, FloatArray>(maxEntries + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, FloatArray>?): Boolean {
                return size > maxEntries
            }
        }

        fun getOrCompute(nh: Int, nw: Int): FloatArray {
            val key = (nh shl 16) or (nw and 0xFFFF)
            synchronized(cache) {
                cache[key]?.let { return it }
            }
            val computed = FloatArray(nh * nw * table.dim)
            computeAntialiasedPosEmbeds(
                posGrid = table.weights,
                posSide = table.posSide,
                dim = table.dim,
                nh = nh,
                nw = nw,
                outBuffer = computed
            )
            synchronized(cache) {
                cache[key] = computed
            }
            return computed
        }
    }

    fun parseConfigJson(jsonStr: String): Config {
        val obj = Json.parseToJsonElement(jsonStr).jsonObject
        return Config(
            bosTokenId = obj["bos_token_id"]?.jsonPrimitive?.long ?: 16001L,
            eosTokenId = obj["eos_token_id"]?.jsonPrimitive?.long ?: 16002L,
            padTokenId = obj["pad_token_id"]?.jsonPrimitive?.long ?: 16000L,
            patchSize = obj["patch_size"]?.jsonPrimitive?.int ?: 16,
            minPatches = obj["min_patches"]?.jsonPrimitive?.int ?: 64,
            maxScale = obj["max_scale"]?.jsonPrimitive?.float ?: 4.0f,
            padToMultipleOf = obj["pad_to_multiple_of"]?.jsonPrimitive?.int ?: 8
        )
    }

    fun naflexTargetSize(
        height: Int,
        width: Int,
        maxPatches: Int = 256,
        patchSize: Int = 16,
        minPatches: Int = 64,
        maxScale: Float = 4.0f
    ): TargetSize {
        var scaleMin = 1e-5
        var scaleMax = maxScale.toDouble()
        while ((scaleMax - scaleMin) >= 1e-5) {
            val scale = 0.5 * (scaleMin + scaleMax)
            val th = max(patchSize, ceil(height * scale / patchSize).toInt() * patchSize)
            val tw = max(patchSize, ceil(width * scale / patchSize).toInt() * patchSize)
            if ((th / patchSize) * (tw / patchSize) <= maxPatches) {
                scaleMin = scale
            } else {
                scaleMax = scale
            }
        }

        var th = max(patchSize, ceil(height * scaleMin / patchSize).toInt() * patchSize)
        var tw = max(patchSize, ceil(width * scaleMin / patchSize).toInt() * patchSize)
        var nh = th / patchSize
        var nw = tw / patchSize

        if (nh * nw < minPatches) {
            var sMin = scaleMin
            var sMax = 100.0
            val targetMin = min(minPatches, maxPatches)
            while ((sMax - sMin) >= 1e-5) {
                val s = 0.5 * (sMin + sMax)
                val candH = max(patchSize, ceil(height * s / patchSize).toInt() * patchSize)
                val candW = max(patchSize, ceil(width * s / patchSize).toInt() * patchSize)
                if ((candH / patchSize) * (candW / patchSize) <= targetMin) {
                    sMin = s
                } else {
                    sMax = s
                }
            }
            th = max(patchSize, ceil(height * sMin / patchSize).toInt() * patchSize)
            tw = max(patchSize, ceil(width * sMin / patchSize).toInt() * patchSize)
            nh = th / patchSize
            nw = tw / patchSize
        }

        return TargetSize(
            targetHeight = th,
            targetWidth = tw,
            nPatchesH = nh,
            nPatchesW = nw
        )
    }

    fun selectBestMaxPatches(
        height: Int,
        width: Int,
        patchSize: Int = 16,
        minPatches: Int = 64,
        maxScale: Float = 4.0f
    ): PatchSelection {
        val hSafe = max(1, height)
        val wSafe = max(1, width)

        val nPatches = IntArray(AUTO_PATCH_TIERS.size)
        val scales = DoubleArray(AUTO_PATCH_TIERS.size)
        val mVis = IntArray(AUTO_PATCH_TIERS.size)

        for (i in AUTO_PATCH_TIERS.indices) {
            val mp = AUTO_PATCH_TIERS[i]
            val t = naflexTargetSize(hSafe, wSafe, mp, patchSize, minPatches, maxScale)
            nPatches[i] = t.nPatches
            scales[i] = min(t.targetHeight.toDouble() / hSafe, t.targetWidth.toDouble() / wSafe)
            mVis[i] = ((t.nPatchesH + 1) / 2) * ((t.nPatchesW + 1) / 2)
        }

        val n128 = nPatches[0]; val s128 = scales[0]; val m128 = mVis[0]
        val n192 = nPatches[1]; val s192 = scales[1]; val m192 = mVis[1]
        val n256 = nPatches[2]; val s256 = scales[2]; val m256 = mVis[2]
        val n384 = nPatches[3]; val m384 = mVis[3]

        if (n128 == n384) {
            return PatchSelection(128, n128, m128)
        }

        val aspect = max(hSafe, wSafe).toDouble() / min(hSafe, wSafe).toDouble()
        val wOverH = wSafe.toDouble() / hSafe.toDouble()
        val isSquare = wOverH in 0.77..1.30
        val isHorizontal = wOverH > 1.30

        if (!isSquare) {
            if (!isHorizontal && s128 >= 1.65 && aspect < 3.8) {
                return PatchSelection(128, n128, m128)
            }
            if (isHorizontal && s128 >= 2.35 && aspect < 3.2) {
                return PatchSelection(128, n128, m128)
            }
        }

        if (n384 > n256) {
            if (
                s256 < 1.28 ||
                (isSquare && s256 < 2.20) ||
                (isHorizontal && s256 < 1.45) ||
                (aspect >= 3.8 && s256 < 1.75) ||
                (aspect >= 5.0 && s256 < 2.20)
            ) {
                return PatchSelection(384, n384, m384)
            }
        }

        if (n192 == n128) return PatchSelection(128, n128, m128)
        if (n256 == n192) return PatchSelection(192, n192, m192)

        if (!isSquare) {
            if (!isHorizontal && s192 >= 1.55 && aspect < 3.6) {
                return PatchSelection(192, n192, m192)
            }
            if (isHorizontal && s192 >= 1.85 && aspect < 3.0) {
                return PatchSelection(192, n192, m192)
            }
        }

        return PatchSelection(256, n256, m256)
    }

    fun parsePosEmbeddingNpy(bytes: ByteArray): PosEmbeddingTable {
        require(bytes.size >= 12) { "NPY buffer too small: ${bytes.size}" }
        require(
            bytes[0] == 0x93.toByte() &&
                bytes[1] == 'N'.code.toByte() &&
                bytes[2] == 'U'.code.toByte() &&
                bytes[3] == 'M'.code.toByte() &&
                bytes[4] == 'P'.code.toByte() &&
                bytes[5] == 'Y'.code.toByte()
        ) { "Invalid NPY magic header" }

        val major = bytes[6].toInt() and 0xFF
        val headerLen: Int
        val dataOffset: Int
        when (major) {
            1 -> {
                headerLen = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
                dataOffset = 10 + headerLen
            }
            2 -> {
                require(bytes.size >= 12)
                headerLen = ByteBuffer.wrap(bytes, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
                dataOffset = 12 + headerLen
            }
            else -> throw IllegalArgumentException("Unsupported NPY version: $major")
        }

        require(dataOffset <= bytes.size) { "Corrupt NPY header length $headerLen" }
        val headerStr = String(bytes, dataOffset - headerLen, headerLen, Charsets.US_ASCII)
        val match = SHAPE_REGEX.find(headerStr)
            ?: throw IllegalArgumentException("Unexpected NPY shape header: $headerStr")

        val nSrc = match.groupValues[1].toInt()
        val dim = match.groupValues[2].toInt()
        val posSide = sqrt(nSrc.toDouble()).roundToInt()
        require(posSide * posSide == nSrc) { "Position embedding source count $nSrc is not square" }

        val expectedFloats = nSrc * dim
        val expectedBytes = expectedFloats * 4
        require(bytes.size - dataOffset >= expectedBytes) {
            "NPY payload truncated: expected $expectedBytes bytes, got ${bytes.size - dataOffset}"
        }

        val weights = FloatArray(expectedFloats)
        ByteBuffer.wrap(bytes, dataOffset, expectedBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer()
            .get(weights)

        return PosEmbeddingTable(posSide = posSide, dim = dim, weights = weights)
    }

    private fun computeAntialiasedWeights1D(outSz: Int, inSz: Int): FloatArray {
        val scale = inSz.toFloat() / outSz.toFloat()
        val invScale = if (scale > 1.0f) 1.0f / scale else 1.0f
        val weights = FloatArray(outSz * inSz)
        for (i in 0 until outSz) {
            val center = scale * (i + 0.5f)
            var sum = 0f
            val rowOffset = i * inSz
            for (j in 0 until inSz) {
                val jCenter = j + 0.5f
                val w = max(0f, 1.0f - abs(jCenter - center) * invScale)
                weights[rowOffset + j] = w
                sum += w
            }
            val denom = max(sum, 1e-12f)
            for (j in 0 until inSz) {
                weights[rowOffset + j] /= denom
            }
        }
        return weights
    }

    fun computeAntialiasedPosEmbeds(
        posGrid: FloatArray,
        posSide: Int,
        dim: Int,
        nh: Int,
        nw: Int,
        outBuffer: FloatArray,
        outOffset: Int = 0
    ) {
        val wh = computeAntialiasedWeights1D(nh, posSide)
        val ww = computeAntialiasedWeights1D(nw, posSide)

        // Two-pass separable 1D weighting: O(nh * posSide * dim + nh * nw * posSide * dim)
        // Skipping zero weights makes the inner pass very fast on 16x16 source grids.
        val rowTemp = FloatArray(posSide * dim)

        for (oy in 0 until nh) {
            rowTemp.fill(0f)
            val whOffset = oy * posSide
            for (sy in 0 until posSide) {
                val wy = wh[whOffset + sy]
                if (wy == 0f) continue
                val srcRowOffset = sy * posSide * dim
                for (k in 0 until posSide * dim) {
                    rowTemp[k] += wy * posGrid[srcRowOffset + k]
                }
            }

            for (ox in 0 until nw) {
                val wwOffset = ox * posSide
                val dstOffset = outOffset + (oy * nw + ox) * dim
                outBuffer.fill(0f, dstOffset, dstOffset + dim)
                for (sx in 0 until posSide) {
                    val wx = ww[wwOffset + sx]
                    if (wx == 0f) continue
                    val tempColOffset = sx * dim
                    for (d in 0 until dim) {
                        outBuffer[dstOffset + d] += wx * rowTemp[tempColOffset + d]
                    }
                }
            }
        }

        val usedEnd = outOffset + nh * nw * dim
        if (usedEnd < outBuffer.size) {
            outBuffer.fill(0f, usedEnd, outBuffer.size)
        }
    }

    fun patchifyNormalizedRgb(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        patchSize: Int,
        nh: Int,
        nw: Int,
        nKeep: Int,
        outPatches: FloatArray
    ) {
        require(width == nw * patchSize && height == nh * patchSize) {
            "Image size ${width}x$height does not match patch grid ${nw}x$nh * $patchSize"
        }
        val patchDim = patchSize * patchSize * 3
        val lut = NORM_RGB_LUT

        for (py in 0 until nh) {
            for (px in 0 until nw) {
                val patchIdx = py * nw + px
                var dstIdx = patchIdx * patchDim
                val yBase = py * patchSize
                val xBase = px * patchSize
                for (dy in 0 until patchSize) {
                    val rowStart = (yBase + dy) * width + xBase
                    for (dx in 0 until patchSize) {
                        val color = argbPixels[rowStart + dx]
                        outPatches[dstIdx++] = lut[(color ushr 16) and 0xFF]
                        outPatches[dstIdx++] = lut[(color ushr 8) and 0xFF]
                        outPatches[dstIdx++] = lut[color and 0xFF]
                    }
                }
            }
        }

        val validFloats = nh * nw * patchDim
        val totalFloats = nKeep * patchDim
        if (validFloats < totalFloats && totalFloats <= outPatches.size) {
            outPatches.fill(0f, validFloats, totalFloats)
        }
    }
}
