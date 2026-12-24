package com.yuu18id.mangatranslator.data.ml.ocr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Projection-profile and valley-cut chunk planner for dense single-block OCR crops
 * (e.g., multi-column CG narration or densely packed captions). Splits oversized masks
 * along line/column gutters so each sub-crop stays high-resolution for Hayai NaFlex.
 */
internal object DenseOcrChunkPlanner {
    private const val MAX_CHUNK_PIXEL_BUDGET = 26_000
    private const val MAX_CHUNKS_PER_BLOCK = 8
    private const val VALLEY_OVERLAP_PX = 2
    private const val VALLEY_DIP_RATIO = 0.72f
    private const val MIN_PACKED_VALLEY_SPACING_PX = 16
    private const val MIN_PACKED_EDGE_MARGIN_PX = 14
    private const val VALLEY_FLANK_WINDOW_PX = 30
    private const val MIN_BAND_THICKNESS_FOR_SPLIT_PX = 12
    private const val MIN_AXIS_ASPECT_FOR_SPLIT = 1.6f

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
            while (j + 1 < span && abs(smoothed[j + 1] - valI) <= 0.05f) {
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
            if (selected.all { abs(cand.splitIdx - it) >= MIN_PACKED_VALLEY_SPACING_PX }) {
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
            abs(vElongation - hElongation) >= 0.4f -> vElongation > hElongation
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
}
