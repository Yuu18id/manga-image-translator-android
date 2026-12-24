package com.yuu18id.mangatranslator.data.ml.ocr

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Reusable direct-buffer and array scratch workspace for [HayaiOcrEngine] so
 * ONNX prefill and autoregressive decode avoid per-block heap/direct-memory churn.
 * Trimmed via [com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry] under memory pressure.
 */
internal class HayaiWorkspace {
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
