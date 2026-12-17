package com.yuu18id.mangatranslator.data.ml.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HayaiNaFlexProcessorTest {

    private fun resolveAssetFile(name: String): File? {
        val candidates = listOf(
            File("src/main/assets/models/$name"),
            File("app/src/main/assets/models/$name")
        )
        return candidates.firstOrNull { it.exists() }
    }

    @Test
    fun selectBestMaxPatchesAndTargetSize_matchPythonReference() {
        data class Golden(
            val h: Int,
            val w: Int,
            val mp: Int,
            val nPatch: Int,
            val mVis: Int,
            val th: Int,
            val tw: Int,
            val nh: Int,
            val nw: Int
        )

        val cases = listOf(
            Golden(40, 20, 128, 50, 15, 160, 80, 10, 5),
            Golden(160, 48, 128, 120, 30, 320, 96, 20, 6),
            Golden(60, 220, 256, 240, 60, 128, 480, 8, 30),
            Golden(240, 240, 384, 361, 100, 304, 304, 19, 19),
            Golden(420, 120, 384, 350, 90, 560, 160, 35, 10),
            Golden(600, 450, 384, 374, 99, 352, 272, 22, 17),
            Golden(32, 320, 256, 250, 75, 80, 800, 5, 50)
        )

        for (c in cases) {
            val sel = HayaiNaFlexProcessor.selectBestMaxPatches(c.h, c.w)
            assertEquals("mp mismatch for (${c.h}, ${c.w})", c.mp, sel.maxPatches)
            assertEquals("nPatches mismatch for (${c.h}, ${c.w})", c.nPatch, sel.nPatches)
            assertEquals("mVis mismatch for (${c.h}, ${c.w})", c.mVis, sel.mVisTokens)

            val target = HayaiNaFlexProcessor.naflexTargetSize(c.h, c.w, maxPatches = sel.maxPatches)
            assertEquals("th mismatch for (${c.h}, ${c.w})", c.th, target.targetHeight)
            assertEquals("tw mismatch for (${c.h}, ${c.w})", c.tw, target.targetWidth)
            assertEquals("nh mismatch for (${c.h}, ${c.w})", c.nh, target.nPatchesH)
            assertEquals("nw mismatch for (${c.h}, ${c.w})", c.nw, target.nPatchesW)
        }
    }

    @Test
    fun parsePosEmbeddingNpy_readsSyntheticV1NpyArrayAccurately() {
        val headerText = "{'descr': '<f4', 'fortran_order': False, 'shape': (4, 2), }"
        val preambleLen = 10 + headerText.length + 1
        val padSpaces = (16 - (preambleLen % 16)) % 16
        val paddedHeader = headerText + " ".repeat(padSpaces) + "\n"
        val headerBytes = paddedHeader.toByteArray(Charsets.US_ASCII)

        val baos = ByteArrayOutputStream()
        baos.write(byteArrayOf(0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte()))
        baos.write(byteArrayOf(1, 0))
        baos.write(byteArrayOf((headerBytes.size and 0xFF).toByte(), ((headerBytes.size shr 8) and 0xFF).toByte()))
        baos.write(headerBytes)

        val floats = floatArrayOf(1.5f, -2.25f, 3.0f, 4.125f, 5.5f, 6.0f, -7.75f, 8.25f)
        val bb = ByteBuffer.allocate(floats.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        floats.forEach { bb.putFloat(it) }
        baos.write(bb.array())

        val parsed = HayaiNaFlexProcessor.parsePosEmbeddingNpy(baos.toByteArray())
        assertEquals(2, parsed.posSide)
        assertEquals(2, parsed.dim)
        assertEquals(floats.size, parsed.weights.size)
        for (i in floats.indices) {
            assertEquals(floats[i], parsed.weights[i], 1e-6f)
        }
    }

    @Test
    fun computeAntialiasedPosEmbeds_matchesPythonReferenceOnRealEmbedding() {
        val file = resolveAssetFile("hayai_pos_embedding.npy") ?: return
        val table = HayaiNaFlexProcessor.parsePosEmbeddingNpy(file.readBytes())
        assertEquals(16, table.posSide)
        assertEquals(768, table.dim)

        val nh = 10
        val nw = 6
        val nKeep = 64
        val out = FloatArray(nKeep * table.dim)
        HayaiNaFlexProcessor.computeAntialiasedPosEmbeds(
            posGrid = table.weights,
            posSide = table.posSide,
            dim = table.dim,
            nh = nh,
            nw = nw,
            outBuffer = out
        )

        val patch0Expected = floatArrayOf(0.59090805f, -0.5409651f, 0.3302386f, -0.11866175f, -0.20696598f)
        val patch59Expected = floatArrayOf(1.0207642f, -0.24315923f, 0.22526167f, -0.16118614f, -0.1294124f)
        val patch17Expected = floatArrayOf(-0.2294115f, -0.056944095f, -0.044409495f, 0.4496711f, -0.12916209f)

        for (d in 0 until 5) {
            assertEquals(patch0Expected[d], out[d], 1e-5f)
            assertEquals(patch59Expected[d], out[59 * 768 + d], 1e-5f)
            assertEquals(patch17Expected[d], out[17 * 768 + 100 + d], 1e-5f)
        }
        // Padded tail patches beyond nh*nw (60..63) must remain zero
        for (i in 60 * 768 until nKeep * 768) {
            assertEquals(0f, out[i], 0f)
        }
    }

    @Test
    fun patchifyNormalizedRgb_ordersPatchesCorrectlyAndPadsTailWithZeros() {
        val patchSize = 2
        val nh = 1
        val nw = 2
        val width = nw * patchSize // 4
        val height = nh * patchSize // 2
        val nKeep = 4
        // Pixels: top row [R=255, G=0, B=0], [0,255,0], [0,0,255], [255,255,255]
        //         bot row [127,127,127], [0,0,0], [10,20,30], [40,50,60]
        fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        val pixels = intArrayOf(
            argb(255, 0, 0), argb(0, 255, 0), argb(0, 0, 255), argb(255, 255, 255),
            argb(127, 127, 127), argb(0, 0, 0), argb(10, 20, 30), argb(40, 50, 60)
        )
        val patchDim = patchSize * patchSize * 3 // 12
        val out = FloatArray(nKeep * patchDim)
        HayaiNaFlexProcessor.patchifyNormalizedRgb(
            argbPixels = pixels,
            width = width,
            height = height,
            patchSize = patchSize,
            nh = nh,
            nw = nw,
            nKeep = nKeep,
            outPatches = out
        )

        // Patch 0 pixel (0,0) = (255, 0, 0) -> (+1, -1, -1)
        assertEquals(1.0f, out[0], 1e-5f)
        assertEquals(-1.0f, out[1], 1e-5f)
        assertEquals(-1.0f, out[2], 1e-5f)
        // Patch 0 pixel (0,1) = (0, 255, 0) -> (-1, +1, -1)
        assertEquals(-1.0f, out[3], 1e-5f)
        assertEquals(1.0f, out[4], 1e-5f)
        assertEquals(-1.0f, out[5], 1e-5f)
        // Patch 1 pixel (1,1) = (40, 50, 60)
        val p1Base = 1 * patchDim + 3 * 3
        assertEquals(40f * (2f / 255f) - 1f, out[p1Base + 0], 1e-5f)
        assertEquals(50f * (2f / 255f) - 1f, out[p1Base + 1], 1e-5f)
        assertEquals(60f * (2f / 255f) - 1f, out[p1Base + 2], 1e-5f)
        // Padded patches 2 & 3 must be zero
        assertTrue((2 * patchDim until nKeep * patchDim).all { out[it] == 0f })
    }

    @Test
    fun parseOnnxConfigJson_readsExpectedHyperparameters() {
        val file = resolveAssetFile("hayai_onnx_config.json") ?: return
        val cfg = HayaiNaFlexProcessor.parseConfigJson(file.readText(Charsets.UTF_8))
        assertEquals(16001L, cfg.bosTokenId)
        assertEquals(16002L, cfg.eosTokenId)
        assertEquals(16000L, cfg.padTokenId)
        assertEquals(16, cfg.patchSize)
        assertEquals(64, cfg.minPatches)
        assertEquals(4.0f, cfg.maxScale, 1e-5f)
        assertEquals(8, cfg.padToMultipleOf)
    }

    @Test
    fun posEmbeddingCache_returnsIdenticalArrayOnHitAndMatchesReference() {
        val file = resolveAssetFile("hayai_pos_embedding.npy") ?: return
        val table = HayaiNaFlexProcessor.parsePosEmbeddingNpy(file.readBytes())
        val cache = HayaiNaFlexProcessor.PosEmbeddingCache(table = table, maxEntries = 3)

        val first = cache.getOrCompute(nh = 10, nw = 6)
        val second = cache.getOrCompute(nh = 10, nw = 6)
        assertTrue("Cache hit must return same array instance", first === second)

        val ref = FloatArray(10 * 6 * table.dim)
        HayaiNaFlexProcessor.computeAntialiasedPosEmbeds(
            posGrid = table.weights,
            posSide = table.posSide,
            dim = table.dim,
            nh = 10,
            nw = 6,
            outBuffer = ref
        )
        assertEquals(ref.size, first.size)
        for (i in ref.indices) {
            assertEquals(ref[i], first[i], 0f)
        }

        // Verify LRU eviction works cleanly beyond maxEntries
        cache.getOrCompute(nh = 8, nw = 8)
        cache.getOrCompute(nh = 6, nw = 10)
        cache.getOrCompute(nh = 12, nw = 4) // evicts (10, 6)
        val recomputed = cache.getOrCompute(nh = 10, nw = 6)
        assertEquals(ref.size, recomputed.size)
        assertEquals(ref[0], recomputed[0], 0f)
    }
}
