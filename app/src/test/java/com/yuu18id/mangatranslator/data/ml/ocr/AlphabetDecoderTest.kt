package com.yuu18id.mangatranslator.data.ml.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlphabetDecoderTest {

    @Test
    fun selectTopKNonBlankTokens_matchesSortedTopIndicesWithoutBoxing() {
        val vocabSize = 100
        val offset = vocabSize // test second timestep offset too
        val logits = FloatArray(vocabSize * 2) { -10f }
        // Make blank (index 0 at offset) highest overall — must still be excluded by non-blank selector
        logits[offset + 0] = 50f
        logits[offset + 12] = 9.5f
        logits[offset + 45] = 7.2f
        logits[offset + 7] = 12.1f
        logits[offset + 88] = 8.0f

        val outIndices = IntArray(3)
        val outLogits = FloatArray(3)
        val count = AlphabetDecoder.selectTopKNonBlankTokens(
            logits = logits,
            offset = offset,
            vocabSize = vocabSize,
            topK = 3,
            outIndices = outIndices,
            outLogits = outLogits
        )

        assertEquals(3, count)
        val picked = outIndices.take(count).toSet()
        assertEquals(setOf(7, 12, 88), picked)
    }

    @Test
    fun decodePrefixBeamSearch_preservesRepeatedCharsSeparatedByBlank() {
        val dictionary = listOf("", "a", "b", "<SP>")
        val vocabSize = dictionary.size
        // Sequence: [a, blank, a, b] -> "aab"
        val steps = 4
        val logits = FloatArray(steps * vocabSize) { -10f }
        logits[0 * vocabSize + 1] = 5f // step 0: a
        logits[1 * vocabSize + 0] = 5f // step 1: blank
        logits[2 * vocabSize + 1] = 5f // step 2: a
        logits[3 * vocabSize + 2] = 5f // step 3: b

        val result = AlphabetDecoder.decodePrefixBeamSearchWithDictionary(
            logits = logits,
            timeSteps = steps,
            vocabSize = vocabSize,
            dictionary = dictionary,
            beamWidth = 4,
            topKPerStep = 3
        )
        assertEquals("aab", result.text)
        assertTrue(result.prob > 0.8f)
    }

    @Test
    fun decodePrefixBeamSearch_doesNotUnderflowOrDropBeamsOnLongSequence() {
        val dictionary = listOf("", "A", "B", "C", "D")
        val vocabSize = dictionary.size
        // 80 steps alternating A/B (~0.59 per step) vs C/D (~0.40 per step) -> 0.59^80 ~= 4.6e-19 << 1e-12
        val steps = 80
        val logits = FloatArray(steps * vocabSize) { -5f }
        for (t in 0 until steps) {
            if (t % 2 == 0) {
                logits[t * vocabSize + 1] = 2.5f // A
                logits[t * vocabSize + 3] = 2.1f // competing C
            } else {
                logits[t * vocabSize + 2] = 2.5f // B
                logits[t * vocabSize + 4] = 2.1f // competing D
            }
        }

        val result = AlphabetDecoder.decodePrefixBeamSearchWithDictionary(
            logits = logits,
            timeSteps = steps,
            vocabSize = vocabSize,
            dictionary = dictionary,
            beamWidth = 8,
            topKPerStep = 4
        )
        assertEquals("AB".repeat(40), result.text)
        assertTrue(
            "Normalized confidence must match per-char geometric mean (~0.59), was ${result.prob}",
            result.prob in 0.50f..0.70f
        )
    }
}
