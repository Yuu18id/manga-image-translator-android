package com.yuu18id.mangatranslator.data.ml.ocr

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AlphabetDecoder @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "MangaTranslator"

        /**
         * Selects up to [topK] highest-logit non-blank token indices (from 1 until [vocabSize])
         * into pre-allocated [outIndices] and [outLogits] primitive arrays without object boxing.
         */
        internal fun selectTopKNonBlankTokens(
            logits: FloatArray,
            offset: Int,
            vocabSize: Int,
            topK: Int,
            outIndices: IntArray,
            outLogits: FloatArray
        ): Int {
            if (topK <= 0 || vocabSize <= 1) return 0
            var heapSize = 0
            for (v in 1 until vocabSize) {
                val score = logits[offset + v]
                if (heapSize < topK) {
                    outIndices[heapSize] = v
                    outLogits[heapSize] = score
                    siftUpMinHeap(outIndices, outLogits, heapSize)
                    heapSize++
                } else if (score > outLogits[0]) {
                    outIndices[0] = v
                    outLogits[0] = score
                    siftDownMinHeap(outIndices, outLogits, 0, heapSize)
                }
            }
            return heapSize
        }

        private fun siftUpMinHeap(indices: IntArray, values: FloatArray, startIdx: Int) {
            var child = startIdx
            while (child > 0) {
                val parent = (child - 1) ushr 1
                if (values[child] >= values[parent]) break
                val tmpV = values[child]
                val tmpI = indices[child]
                values[child] = values[parent]
                indices[child] = indices[parent]
                values[parent] = tmpV
                indices[parent] = tmpI
                child = parent
            }
        }

        private fun siftDownMinHeap(indices: IntArray, values: FloatArray, startIdx: Int, size: Int) {
            var parent = startIdx
            while (true) {
                val left = (parent shl 1) + 1
                if (left >= size) break
                val right = left + 1
                val smallest = if (right < size && values[right] < values[left]) right else left
                if (values[parent] <= values[smallest]) break
                val tmpV = values[parent]
                val tmpI = indices[parent]
                values[parent] = values[smallest]
                indices[parent] = indices[smallest]
                values[smallest] = tmpV
                indices[smallest] = tmpI
                parent = smallest
            }
        }
        /**
         * CTC Prefix Beam Search decoder with multi-path alignment merging and
         * per-step log-probability scaling so long lines never underflow.
         */
        internal fun decodePrefixBeamSearchWithDictionary(
            logits: FloatArray,
            timeSteps: Int,
            vocabSize: Int,
            dictionary: List<String>,
            beamWidth: Int = 8,
            topKPerStep: Int = 25,
            blankIndex: Int = 0
        ): DecodeResult {
            if (timeSteps <= 0 || vocabSize <= 0 || logits.isEmpty()) {
                return DecodeResult("", 0f, emptyList(), emptyList())
            }

            var currentBeams: Map<List<Int>, BeamState> = mapOf(
                emptyList<Int>() to BeamState(pBlank = 1.0, pNonBlank = 0.0, timesteps = emptyList())
            )
            var scaleLogProb = 0.0

            val topIndices = IntArray(topKPerStep.coerceAtLeast(1))
            val topLogits = FloatArray(topKPerStep.coerceAtLeast(1))
            val candTokens = IntArray(topKPerStep.coerceAtLeast(1) + 1)
            val candProbs = DoubleArray(topKPerStep.coerceAtLeast(1) + 1)

            for (t in 0 until timeSteps) {
                val offset = t * vocabSize

                // 1. Find max logit for stable softmax
                var maxLogit = -Float.MAX_VALUE
                for (v in 0 until vocabSize) {
                    val l = logits[offset + v]
                    if (l > maxLogit) maxLogit = l
                }

                // 2. Compute sum of exp for softmax
                var sumExp = 0.0
                for (v in 0 until vocabSize) {
                    sumExp += kotlin.math.exp((logits[offset + v] - maxLogit).toDouble())
                }
                val logSumExp = kotlin.math.ln(sumExp)

                // 3. Extract blank (0) + primitive Top-K non-blank tokens without PriorityQueue/Pair boxing
                var candCount = 0
                candTokens[candCount] = blankIndex
                candProbs[candCount] = kotlin.math.exp((logits[offset + blankIndex] - maxLogit).toDouble() - logSumExp)
                candCount++

                val topCount = selectTopKNonBlankTokens(
                    logits = logits,
                    offset = offset,
                    vocabSize = vocabSize,
                    topK = topKPerStep,
                    outIndices = topIndices,
                    outLogits = topLogits
                )
                for (k in 0 until topCount) {
                    val p = kotlin.math.exp((topLogits[k] - maxLogit).toDouble() - logSumExp)
                    if (p > 1e-6) {
                        candTokens[candCount] = topIndices[k]
                        candProbs[candCount] = p
                        candCount++
                    }
                }

                // 4. Update beams
                val nextBeams = HashMap<List<Int>, BeamState>(beamWidth * 4)

                for ((prefix, state) in currentBeams) {
                    val pTotal = state.totalProb
                    if (pTotal <= 1e-12) continue

                    for (ci in 0 until candCount) {
                        val c = candTokens[ci]
                        val pC = candProbs[ci]
                        if (c == blankIndex) {
                            val existing = nextBeams[prefix]
                            val newBlank = (existing?.pBlank ?: 0.0) + pTotal * pC
                            val newNonBlank = existing?.pNonBlank ?: 0.0
                            val ts = existing?.timesteps ?: state.timesteps
                            nextBeams[prefix] = BeamState(newBlank, newNonBlank, ts)
                        } else {
                            val lastChar = prefix.lastOrNull()
                            if (lastChar == c) {
                                // Same character without intervening blank -> collapses into same prefix
                                val existingSame = nextBeams[prefix]
                                val newNonBlankSame = (existingSame?.pNonBlank ?: 0.0) + state.pNonBlank * pC
                                val newBlankSame = existingSame?.pBlank ?: 0.0
                                val tsSame = existingSame?.timesteps ?: state.timesteps
                                nextBeams[prefix] = BeamState(newBlankSame, newNonBlankSame, tsSame)

                                // Same character with intervening blank -> extends prefix
                                val newPrefix = prefix + c
                                val existingExt = nextBeams[newPrefix]
                                val newNonBlankExt = (existingExt?.pNonBlank ?: 0.0) + state.pBlank * pC
                                val newBlankExt = existingExt?.pBlank ?: 0.0
                                val tsExt = existingExt?.timesteps ?: (state.timesteps + t)
                                nextBeams[newPrefix] = BeamState(newBlankExt, newNonBlankExt, tsExt)
                            } else {
                                // Different character -> extends prefix
                                val newPrefix = prefix + c
                                val existingExt = nextBeams[newPrefix]
                                val newNonBlankExt = (existingExt?.pNonBlank ?: 0.0) + pTotal * pC
                                val newBlankExt = existingExt?.pBlank ?: 0.0
                                val tsExt = existingExt?.timesteps ?: (state.timesteps + t)
                                nextBeams[newPrefix] = BeamState(newBlankExt, newNonBlankExt, tsExt)
                            }
                        }
                    }
                }

                if (nextBeams.isEmpty()) break

                // 5. Prune next beams to beamWidth and normalize by top beam probability
                val pruned = nextBeams.entries
                    .sortedByDescending { it.value.totalProb }
                    .take(beamWidth)

                val maxBeamProb = pruned.firstOrNull()?.value?.totalProb ?: 1.0
                if (maxBeamProb > 0.0) {
                    scaleLogProb += kotlin.math.ln(maxBeamProb)
                    val invMax = 1.0 / maxBeamProb
                    currentBeams = pruned.associate { entry ->
                        entry.key to BeamState(
                            pBlank = entry.value.pBlank * invMax,
                            pNonBlank = entry.value.pNonBlank * invMax,
                            timesteps = entry.value.timesteps
                        )
                    }
                } else {
                    currentBeams = pruned.associate { it.key to it.value }
                }
            }

            val bestEntry = currentBeams.maxByOrNull { it.value.totalProb }
            val winningPrefix = bestEntry?.key ?: emptyList()
            val winningState = bestEntry?.value

            if (winningPrefix.isEmpty()) {
                return DecodeResult("", 0f, emptyList(), emptyList())
            }

            val chars = mutableListOf<String>()
            val validTimesteps = mutableListOf<Int>()
            for (i in winningPrefix.indices) {
                val tokenIdx = winningPrefix[i]
                var ch = dictionary.getOrElse(tokenIdx) { "" }
                if (ch == "<SP>") ch = " "
                if (ch.isNotEmpty() && !ch.startsWith("<UNK>") && !ch.startsWith("<PAD>") && !ch.startsWith("<UNUSED")) {
                    chars.add(ch)
                    if (winningState != null && i < winningState.timesteps.size) {
                        validTimesteps.add(winningState.timesteps[i])
                    } else if (i < timeSteps) {
                        validTimesteps.add(i)
                    }
                }
            }

            val fullText = chars.joinToString("")
            val confidence = winningState?.let {
                val totalSeqLogProb = (scaleLogProb + kotlin.math.ln(it.totalProb.coerceAtLeast(1e-300))).coerceAtMost(0.0)
                val avgLogProb = totalSeqLogProb / (chars.size.coerceAtLeast(1))
                kotlin.math.exp(avgLogProb).toFloat().coerceIn(0f, 1f)
            } ?: 0.5f

            try {
                Log.d(TAG, "      [BeamSearch (width=$beamWidth)] tokens=$winningPrefix => \"$fullText\" (conf=${"%.3f".format(confidence)})")
            } catch (_: Throwable) {}
            return DecodeResult(fullText, confidence, validTimesteps, chars)
        }
    }

    private var dictionary: List<String> = emptyList()
    private val blankIndex = 0

    init {
        loadAlphabet()
    }

    fun loadAlphabet(file: File? = null) {
        dictionary = try {
            if (file != null && file.exists()) {
                val lines = file.readLines().map { it.trimEnd('\n', '\r') }
                Log.i(TAG, "Loaded alphabet from file: ${lines.size} tokens")
                lines
            } else {
                val lines = context.assets.open("alphabet-all-v5.txt").bufferedReader().readLines().map { it.trimEnd('\n', '\r') }
                Log.i(TAG, "Loaded alphabet from assets: ${lines.size} tokens")
                lines
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load alphabet: ${e.message}", e)
            emptyList()
        }
    }

    data class DecodeResult(
        val text: String,
        val prob: Float,
        val validTimesteps: List<Int>,
        val chars: List<String>
    )

    private data class BeamState(
        val pBlank: Double,
        val pNonBlank: Double,
        val timesteps: List<Int>
    ) {
        val totalProb: Double get() = pBlank + pNonBlank
    }

    /**
     * CTC Prefix Beam Search decoder with multi-path alignment merging and
     * per-step log-probability scaling so long lines never underflow.
     */
    fun decodePrefixBeamSearch(
        logits: FloatArray,
        timeSteps: Int,
        vocabSize: Int,
        beamWidth: Int = 8,
        topKPerStep: Int = 25
    ): DecodeResult {
        val result = decodePrefixBeamSearchWithDictionary(
            logits = logits,
            timeSteps = timeSteps,
            vocabSize = vocabSize,
            dictionary = dictionary,
            beamWidth = beamWidth,
            topKPerStep = topKPerStep,
            blankIndex = blankIndex
        )
        if (result.chars.isEmpty() && result.text.isEmpty() && timeSteps > 0 && vocabSize > 0 && logits.isNotEmpty()) {
            return decodeGreedy(logits, timeSteps, vocabSize)
        }
        return result
    }

    fun decodeGreedy(logits: FloatArray, timeSteps: Int, vocabSize: Int): DecodeResult {
        val validTimesteps = mutableListOf<Int>()
        val chars = mutableListOf<String>()
        var lastCh = blankIndex
        val predictedIndices = mutableListOf<Int>()
        var totalLogProb = 0.0
        var charCount = 0

        for (t in 0 until timeSteps) {
            val offset = t * vocabSize
            var maxLogit = -Float.MAX_VALUE
            var bestIndex = 0

            for (v in 0 until vocabSize) {
                val logit = logits[offset + v]
                if (logit > maxLogit) {
                    maxLogit = logit
                    bestIndex = v
                }
            }

            if (bestIndex != 0) {
                predictedIndices.add(bestIndex)
            }

            if (bestIndex != lastCh && bestIndex != blankIndex) {
                var ch = dictionary.getOrElse(bestIndex) { "" }
                if (ch == "<SP>") ch = " "
                if (ch.isNotEmpty() && !ch.startsWith("<UNK>") && !ch.startsWith("<PAD>") && !ch.startsWith("<UNUSED")) {
                    chars.add(ch)
                    validTimesteps.add(t)

                    // Compute log-softmax for this token using log-sum-exp
                    var sumExp = 0.0
                    for (v in 0 until vocabSize) {
                        sumExp += kotlin.math.exp((logits[offset + v] - maxLogit).toDouble())
                    }
                    val logProb = -kotlin.math.ln(sumExp)
                    totalLogProb += logProb
                    charCount++
                }
            }
            lastCh = bestIndex
        }

        val fullText = chars.joinToString("")
        val prob = if (charCount > 0) {
            kotlin.math.exp(totalLogProb / charCount).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }

        if (predictedIndices.isNotEmpty()) {
            Log.d(TAG, "      [CTC Timesteps: $timeSteps] Non-blank tokens: $predictedIndices => \"$fullText\" (prob=${"%.3f".format(prob)})")
        }
        return DecodeResult(fullText, prob, validTimesteps, chars)
    }
}
