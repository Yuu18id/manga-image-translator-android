package com.yuu18id.mangatranslator.data.ml.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Singleton
class OcrPreProcessor @Inject constructor() {

    internal data class BoxF(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = max(0f, right - left)
        val height: Float get() = max(0f, bottom - top)
        val area: Float get() = width * height
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    internal data class IntBox(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = max(0, right - left)
        val height: Int get() = max(0, bottom - top)
    }

    internal data class OverlapSplitCandidate(
        val neighborInCrop: IntBox,
        val overlapInCrop: IntBox,
        val splitVertically: Boolean,
        val neighborOnHighSide: Boolean,
        val trimCropEdge: Boolean
    )

    internal data class NeighborCropPlan(
        val cropBox: IntBox,
        val targetCoreInCrop: IntBox,
        val staticMasksInCrop: List<IntBox>,
        val overlapSplits: List<OverlapSplitCandidate>
    ) {
        val hasNeighborInteractions: Boolean
            get() = staticMasksInCrop.isNotEmpty() || overlapSplits.isNotEmpty()
    }

    companion object {
        private const val WHITE_ARGB = 0xFFFFFFFF.toInt()
        private const val MAX_BLOCK_PAD = 24f
        private const val ENCLOSING_CONTAINMENT_THRESHOLD = 0.70f
        private const val SIDE_CLAMP_COVERAGE_RATIO = 0.55f
        private const val EDGE_TRIM_COVERAGE_RATIO = 0.80f
        private const val SPLIT_AXIS_HYSTERESIS = 0.05f
        private const val MIN_TRIMMED_DIM_PX = 16
        private const val MIN_RETAINED_RATIO = 0.40f
        private const val SEAM_GUTTER_EXTEND_PX = 14
        private const val SEAM_BAND_TARGET_HEIGHT_PX = 24
        private const val MIN_BAND_SPLIT_SPAN_PX = 48
        private const val MAX_SEAM_BANDS = 10
        private const val DIVIDER_WALL_MIN_DENSITY = 0.68f
        private const val DIVIDER_WALL_MAX_THICKNESS_PX = 6

        internal fun buildNeighborCropPlan(
            target: BoxF,
            targetLines: List<BoxF>,
            neighborRegions: List<BoxF>,
            padX: Int,
            padY: Int,
            imageWidth: Int,
            imageHeight: Int
        ): NeighborCropPlan {
            val safeW = max(1, imageWidth)
            val safeH = max(1, imageHeight)

            var cropLeft = max(0, target.left.toInt() - padX)
            var cropTop = max(0, target.top.toInt() - padY)
            var cropRight = min(safeW, target.right.toInt() + padX)
            var cropBottom = min(safeH, target.bottom.toInt() + padY)

            val rectLeftInt = target.left.toInt().coerceIn(0, safeW)
            val rectTopInt = target.top.toInt().coerceIn(0, safeH)
            val rectRightInt = ceil(target.right.toDouble()).toInt().coerceIn(rectLeftInt, safeW)
            val rectBottomInt = ceil(target.bottom.toDouble()).toInt().coerceIn(rectTopInt, safeH)

            val validLines = targetLines.ifEmpty { listOf(target) }
            val targetTextArea = validLines.sumOf { it.area.toDouble() }.toFloat().coerceAtLeast(1f)
            val activeNeighbors = mutableListOf<BoxF>()

            // Pass 1: Filter out enclosing boxes and clamp facing padding to gap midpoints (or edge when overlapping)
            for (n in neighborRegions) {
                if (n.width <= 1f || n.height <= 1f) continue

                var lineInterArea = 0f
                for (line in validLines) {
                    val lw = max(0f, min(line.right, n.right) - max(line.left, n.left))
                    val lh = max(0f, min(line.bottom, n.bottom) - max(line.top, n.top))
                    lineInterArea += lw * lh
                }
                val contTargetInN = (lineInterArea / targetTextArea).coerceAtMost(1f)
                val contNInTarget = if (n.area > 0f) (lineInterArea / n.area).coerceAtMost(1f) else 0f
                if (max(contTargetInN, contNInTarget) >= ENCLOSING_CONTAINMENT_THRESHOLD) {
                    continue
                }

                if (n.right <= cropLeft || n.left >= cropRight || n.bottom <= cropTop || n.top >= cropBottom) {
                    continue
                }
                activeNeighbors.add(n)

                val rawVOverlap = min(target.bottom, n.bottom) - max(target.top, n.top)
                val rawHOverlap = min(target.right, n.right) - max(target.left, n.left)
                val vCoverageTarget = if (target.height > 0f) rawVOverlap / target.height else 0f
                val hCoverageTarget = if (target.width > 0f) rawHOverlap / target.width else 0f
                val vAxisRatio = rawVOverlap / min(target.height, n.height).coerceAtLeast(1f)
                val hAxisRatio = rawHOverlap / min(target.width, n.width).coerceAtLeast(1f)

                if (rawVOverlap > 0f && vCoverageTarget >= SIDE_CLAMP_COVERAGE_RATIO && (rawHOverlap <= 0f || vAxisRatio >= hAxisRatio)) {
                    if (n.centerX >= target.centerX) {
                        val clampR = if (n.left >= target.right) {
                            max(rectRightInt, floor(((target.right + n.left) * 0.5f).toDouble()).toInt())
                        } else {
                            rectRightInt
                        }
                        cropRight = min(cropRight, max(rectLeftInt + 2, clampR))
                    } else {
                        val clampL = if (n.right <= target.left) {
                            min(rectLeftInt, ceil(((n.right + target.left) * 0.5f).toDouble()).toInt())
                        } else {
                            rectLeftInt
                        }
                        cropLeft = max(cropLeft, min(rectRightInt - 2, clampL))
                    }
                } else if (rawHOverlap > 0f && hCoverageTarget >= SIDE_CLAMP_COVERAGE_RATIO) {
                    if (n.centerY >= target.centerY) {
                        val clampB = if (n.top >= target.bottom) {
                            max(rectBottomInt, floor(((target.bottom + n.top) * 0.5f).toDouble()).toInt())
                        } else {
                            rectBottomInt
                        }
                        cropBottom = min(cropBottom, max(rectTopInt + 2, clampB))
                    } else {
                        val clampT = if (n.bottom <= target.top) {
                            min(rectTopInt, ceil(((n.bottom + target.top) * 0.5f).toDouble()).toInt())
                        } else {
                            rectTopInt
                        }
                        cropTop = max(cropTop, min(rectBottomInt - 2, clampT))
                    }
                }
            }

            if (cropRight <= cropLeft + 2 || cropBottom <= cropTop + 2) {
                return NeighborCropPlan(
                    cropBox = IntBox(cropLeft, cropTop, cropRight, cropBottom),
                    targetCoreInCrop = IntBox(0, 0, max(0, cropRight - cropLeft), max(0, cropBottom - cropTop)),
                    staticMasksInCrop = emptyList(),
                    overlapSplits = emptyList()
                )
            }

            val cropW = cropRight - cropLeft
            val cropH = cropBottom - cropTop
            val cropBox = IntBox(cropLeft, cropTop, cropRight, cropBottom)
            val targetCoreInCrop = IntBox(
                left = (rectLeftInt - cropLeft).coerceIn(0, cropW - 1),
                top = (rectTopInt - cropTop).coerceIn(0, cropH - 1),
                right = (rectRightInt - cropLeft).coerceIn(1, cropW),
                bottom = (rectBottomInt - cropTop).coerceIn(1, cropH)
            )

            val staticMasks = mutableListOf<IntBox>()
            val overlapSplits = mutableListOf<OverlapSplitCandidate>()

            // Pass 2: For any neighbor still touching cropBox, plan static non-overlapping masks + overlap projection cuts
            for (n in activeNeighbors) {
                val nLeftInCrop = floor((n.left - cropLeft).toDouble()).toInt().coerceIn(0, cropW)
                val nTopInCrop = floor((n.top - cropTop).toDouble()).toInt().coerceIn(0, cropH)
                val nRightInCrop = ceil((n.right - cropLeft).toDouble()).toInt().coerceIn(0, cropW)
                val nBottomInCrop = ceil((n.bottom - cropTop).toDouble()).toInt().coerceIn(0, cropH)
                if (nRightInCrop <= nLeftInCrop || nBottomInCrop <= nTopInCrop) continue

                val nInCrop = IntBox(nLeftInCrop, nTopInCrop, nRightInCrop, nBottomInCrop)

                val overlappingLines = validLines.filter { line ->
                    min(line.right, n.right) > max(line.left, n.left) &&
                        min(line.bottom, n.bottom) > max(line.top, n.top)
                }

                if (overlappingLines.isEmpty()) {
                    // Pure padding bleed outside target lines: safe to mask entire neighbor intersection
                    staticMasks.add(nInCrop)
                    continue
                }

                val oLeft = max(nLeftInCrop, floor((overlappingLines.minOf { it.left } - cropLeft).toDouble()).toInt().coerceIn(0, cropW))
                val oTop = max(nTopInCrop, floor((overlappingLines.minOf { it.top } - cropTop).toDouble()).toInt().coerceIn(0, cropH))
                val oRight = min(nRightInCrop, ceil((overlappingLines.maxOf { it.right } - cropLeft).toDouble()).toInt().coerceIn(0, cropW))
                val oBottom = min(nBottomInCrop, ceil((overlappingLines.maxOf { it.bottom } - cropTop).toDouble()).toInt().coerceIn(0, cropH))

                if (oRight <= oLeft || oBottom <= oTop) {
                    staticMasks.add(nInCrop)
                    continue
                }

                val rawVOverlap = (oBottom - oTop).toFloat()
                val rawHOverlap = (oRight - oLeft).toFloat()
                val vRatio = rawVOverlap / min(target.height, n.height).coerceAtLeast(1f)
                val hRatio = rawHOverlap / min(target.width, n.width).coerceAtLeast(1f)
                val splitVertically = if (abs(vRatio - hRatio) >= SPLIT_AXIS_HYSTERESIS) {
                    vRatio >= hRatio
                } else {
                    rawHOverlap <= rawVOverlap
                }

                val neighborOnHighSide = if (splitVertically) {
                    n.centerX >= target.centerX
                } else {
                    n.centerY >= target.centerY
                }

                // Also statically mask any portion of n that sits strictly outside target on the non-split axis
                // (e.g., upper/lower corner protrusion on a staggered/diagonal fused balloon)
                if (splitVertically) {
                    if (nTopInCrop < oTop) {
                        staticMasks.add(IntBox(nLeftInCrop, nTopInCrop, nRightInCrop, oTop))
                    }
                    if (nBottomInCrop > oBottom) {
                        staticMasks.add(IntBox(nLeftInCrop, oBottom, nRightInCrop, nBottomInCrop))
                    }
                } else {
                    if (nLeftInCrop < oLeft) {
                        staticMasks.add(IntBox(nLeftInCrop, nTopInCrop, oLeft, nBottomInCrop))
                    }
                    if (nRightInCrop > oRight) {
                        staticMasks.add(IntBox(oRight, nTopInCrop, nRightInCrop, nBottomInCrop))
                    }
                }

                val canTrimEdge = if (splitVertically) {
                    target.height > 0f && (rawVOverlap / target.height) >= EDGE_TRIM_COVERAGE_RATIO
                } else {
                    target.width > 0f && (rawHOverlap / target.width) >= EDGE_TRIM_COVERAGE_RATIO
                }

                overlapSplits.add(
                    OverlapSplitCandidate(
                        neighborInCrop = nInCrop,
                        overlapInCrop = IntBox(oLeft, oTop, oRight, oBottom),
                        splitVertically = splitVertically,
                        neighborOnHighSide = neighborOnHighSide,
                        trimCropEdge = canTrimEdge
                    )
                )
            }

            return NeighborCropPlan(
                cropBox = cropBox,
                targetCoreInCrop = targetCoreInCrop,
                staticMasksInCrop = staticMasks,
                overlapSplits = overlapSplits
            )
        }

        internal fun estimateBackgroundRgb(
            pixels: IntArray,
            cropW: Int,
            cropH: Int,
            coreBox: IntBox
        ): Int {
            if (pixels.isEmpty() || cropW <= 0 || cropH <= 0) return Color.WHITE
            val x0 = coreBox.left.coerceIn(0, cropW - 1)
            val y0 = coreBox.top.coerceIn(0, cropH - 1)
            val x1 = coreBox.right.coerceIn(x0 + 1, cropW)
            val y1 = coreBox.bottom.coerceIn(y0 + 1, cropH)

            val sampleW = x1 - x0
            val sampleH = y1 - y0
            val area = sampleW * sampleH
            val step = max(1, kotlin.math.sqrt(area.toDouble() / 2048.0).toInt())

            val binCounts = IntArray(4096)
            val binR = LongArray(4096)
            val binG = LongArray(4096)
            val binB = LongArray(4096)

            var totalSamples = 0
            var y = y0
            while (y < y1) {
                val rowOff = y * cropW
                var x = x0
                while (x < x1) {
                    val p = pixels[rowOff + x]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val bin = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                    binCounts[bin]++
                    binR[bin] += r.toLong()
                    binG[bin] += g.toLong()
                    binB[bin] += b.toLong()
                    totalSamples++
                    x += step
                }
                y += step
            }
            if (totalSamples == 0) return WHITE_ARGB

            var bestBin = 0
            var bestCount = -1
            for (bin in 0 until 4096) {
                if (binCounts[bin] > bestCount) {
                    bestCount = binCounts[bin]
                    bestBin = bin
                }
            }
            if (bestCount <= 0) return WHITE_ARGB
            val avgR = (binR[bestBin] / bestCount).toInt().coerceIn(0, 255)
            val avgG = (binG[bestBin] / bestCount).toInt().coerceIn(0, 255)
            val avgB = (binB[bestBin] / bestCount).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
        }

        internal data class SeamBandCut(
            val orthoStart: Int,
            val orthoEnd: Int,
            val cut: Int
        )

        internal data class SeamSearchWindow(
            val axisStart: Int,
            val axisEnd: Int,
            val hasInkBefore: Boolean,
            val hasInkAfter: Boolean
        )

        internal fun findBestProjectionCut(
            pixels: IntArray,
            cropW: Int,
            cropH: Int,
            bgRgb: Int,
            overlapBox: IntBox,
            splitVertically: Boolean,
            neighborOnHighSide: Boolean = true
        ): Int {
            return computePiecewiseSeamCuts(
                pixels = pixels,
                cropW = cropW,
                cropH = cropH,
                bgRgb = bgRgb,
                overlapBox = overlapBox,
                splitVertically = splitVertically,
                neighborOnHighSide = neighborOnHighSide
            ).first
        }

        private fun computeSliceInkCount(
            pixels: IntArray,
            cropW: Int,
            axisCoord: Int,
            orthoStart: Int,
            orthoEnd: Int,
            splitVertically: Boolean,
            bgR: Int,
            bgG: Int,
            bgB: Int,
            bgLum: Int
        ): Int {
            var ink = 0
            if (splitVertically) {
                for (y in orthoStart until orthoEnd) {
                    if (isInkPixel(pixels[y * cropW + axisCoord], bgR, bgG, bgB, bgLum)) ink++
                }
            } else {
                val rowOff = axisCoord * cropW
                for (x in orthoStart until orthoEnd) {
                    if (isInkPixel(pixels[rowOff + x], bgR, bgG, bgB, bgLum)) ink++
                }
            }
            return ink
        }

        private fun expandSeamSearchWindow(
            pixels: IntArray,
            cropW: Int,
            axisStart: Int,
            axisEnd: Int,
            axisMax: Int,
            orthoStart: Int,
            orthoEnd: Int,
            splitVertically: Boolean,
            bgR: Int,
            bgG: Int,
            bgB: Int,
            bgLum: Int
        ): SeamSearchWindow {
            val orthoSpan = (orthoEnd - orthoStart).coerceAtLeast(1)
            val lowInkTol = max(1, orthoSpan / 80)
            val substantialInk = max(3, orthoSpan / 18)

            var sx0 = axisStart
            var stepsLeft = 0
            var hasInkBefore = false
            while (sx0 > 0 && stepsLeft < SEAM_GUTTER_EXTEND_PX) {
                val c = computeSliceInkCount(
                    pixels, cropW, sx0 - 1, orthoStart, orthoEnd, splitVertically, bgR, bgG, bgB, bgLum
                )
                if (c > lowInkTol) {
                    hasInkBefore = c >= substantialInk
                    break
                }
                sx0--
                stepsLeft++
            }
            if (!hasInkBefore && sx0 > 0) {
                val edgeInk = computeSliceInkCount(
                    pixels, cropW, sx0 - 1, orthoStart, orthoEnd, splitVertically, bgR, bgG, bgB, bgLum
                )
                hasInkBefore = edgeInk >= substantialInk
            }
            if (!hasInkBefore) {
                sx0 = axisStart
            }

            var sx1 = axisEnd
            var stepsRight = 0
            var hasInkAfter = false
            while (sx1 < axisMax && stepsRight < SEAM_GUTTER_EXTEND_PX) {
                val c = computeSliceInkCount(
                    pixels, cropW, sx1, orthoStart, orthoEnd, splitVertically, bgR, bgG, bgB, bgLum
                )
                if (c > lowInkTol) {
                    hasInkAfter = c >= substantialInk
                    break
                }
                sx1++
                stepsRight++
            }
            if (!hasInkAfter && sx1 < axisMax) {
                val edgeInk = computeSliceInkCount(
                    pixels, cropW, sx1, orthoStart, orthoEnd, splitVertically, bgR, bgG, bgB, bgLum
                )
                hasInkAfter = edgeInk >= substantialInk
            }
            if (!hasInkAfter) {
                sx1 = axisEnd
            }

            return SeamSearchWindow(
                axisStart = sx0,
                axisEnd = sx1,
                hasInkBefore = hasInkBefore,
                hasInkAfter = hasInkAfter
            )
        }

        private fun computePiecewiseSeamCuts(
            pixels: IntArray,
            cropW: Int,
            cropH: Int,
            bgRgb: Int,
            overlapBox: IntBox,
            splitVertically: Boolean,
            neighborOnHighSide: Boolean
        ): Pair<Int, List<SeamBandCut>> {
            val bgR = (bgRgb ushr 16) and 0xFF
            val bgG = (bgRgb ushr 8) and 0xFF
            val bgB = bgRgb and 0xFF
            val bgLum = (299 * bgR + 587 * bgG + 114 * bgB) / 1000

            val x0 = overlapBox.left.coerceIn(0, max(0, cropW - 1))
            val x1 = overlapBox.right.coerceIn(min(cropW, x0 + 1), cropW)
            val y0 = overlapBox.top.coerceIn(0, max(0, cropH - 1))
            val y1 = overlapBox.bottom.coerceIn(min(cropH, y0 + 1), cropH)

            val origAxisStart = if (splitVertically) x0 else y0
            val origAxisEnd = if (splitVertically) x1 else y1
            val origOrthoStart = if (splitVertically) y0 else x0
            val origOrthoEnd = if (splitVertically) y1 else x1
            val axisMax = if (splitVertically) cropW else cropH

            val rawOrtho = origOrthoEnd - origOrthoStart
            val inset = if (rawOrtho >= 32) min(12, (rawOrtho * 0.08f).roundToInt()) else 0
            val globalOrthoStart = (origOrthoStart + inset).coerceIn(origOrthoStart, max(origOrthoStart, origOrthoEnd - 1))
            val globalOrthoEnd = (origOrthoEnd - inset).coerceIn(globalOrthoStart + 1, origOrthoEnd)

            val window = expandSeamSearchWindow(
                pixels = pixels,
                cropW = cropW,
                axisStart = origAxisStart,
                axisEnd = origAxisEnd,
                axisMax = axisMax,
                orthoStart = globalOrthoStart,
                orthoEnd = globalOrthoEnd,
                splitVertically = splitVertically,
                bgR = bgR,
                bgG = bgG,
                bgB = bgB,
                bgLum = bgLum
            )

            val searchSpan = window.axisEnd - window.axisStart
            if (searchSpan <= 2) {
                val mid = (window.axisStart + window.axisEnd) / 2
                return mid to listOf(SeamBandCut(origOrthoStart, origOrthoEnd, mid))
            }

            val bandCount = if (rawOrtho >= MIN_BAND_SPLIT_SPAN_PX) {
                (rawOrtho / SEAM_BAND_TARGET_HEIGHT_PX).coerceIn(2, MAX_SEAM_BANDS)
            } else {
                1
            }

            val bandBounds = Array(bandCount) { idx ->
                val bs = origOrthoStart + (idx * rawOrtho) / bandCount
                val be = origOrthoStart + ((idx + 1) * rawOrtho) / bandCount
                bs to max(bs + 1, be)
            }

            val bandCounts = Array(bandCount) { IntArray(searchSpan) }
            val globalCounts = IntArray(searchSpan)

            for (b in 0 until bandCount) {
                val (bs, be) = bandBounds[b]
                val counts = bandCounts[b]
                if (splitVertically) {
                    for (y in bs until be) {
                        val rowOff = y * cropW
                        val inGlobal = y in globalOrthoStart until globalOrthoEnd
                        for (dx in 0 until searchSpan) {
                            if (isInkPixel(pixels[rowOff + window.axisStart + dx], bgR, bgG, bgB, bgLum)) {
                                counts[dx]++
                                if (inGlobal) globalCounts[dx]++
                            }
                        }
                    }
                } else {
                    for (dy in 0 until searchSpan) {
                        val rowOff = (window.axisStart + dy) * cropW
                        var ink = 0
                        var gInk = 0
                        for (x in bs until be) {
                            if (isInkPixel(pixels[rowOff + x], bgR, bgG, bgB, bgLum)) {
                                ink++
                                if (x in globalOrthoStart until globalOrthoEnd) gInk++
                            }
                        }
                        counts[dy] = ink
                        globalCounts[dy] += gInk
                    }
                }
            }

            val rawAnchor = (((origAxisStart + origAxisEnd) / 2) - window.axisStart).coerceIn(0, searchSpan - 1)
            val globalOffset = pickBestSeamOffset(
                counts = globalCounts,
                crossSpan = (globalOrthoEnd - globalOrthoStart).coerceAtLeast(1),
                anchorOffset = rawAnchor,
                hasInkBeforeWindow = window.hasInkBefore,
                hasInkAfterWindow = window.hasInkAfter,
                neighborOnHighSide = neighborOnHighSide
            )
            val globalCut = (window.axisStart + globalOffset).coerceIn(window.axisStart, window.axisEnd)

            if (bandCount == 1) {
                return globalCut to listOf(SeamBandCut(origOrthoStart, origOrthoEnd, globalCut))
            }

            // If globalCut sits on a completely clean zero-ink column strictly inside the overlap window,
            // it already cleanly separates both sides without needing piecewise curve adjustments.
            val globalSplitsInterior = globalCut > origAxisStart + 2 && globalCut < origAxisEnd - 2
            val globalTotalInk = bandCounts.sumOf { it[globalOffset] }
            if (globalTotalInk == 0 && globalSplitsInterior) {
                return globalCut to listOf(SeamBandCut(origOrthoStart, origOrthoEnd, globalCut))
            }

            val maxDrift = max(20, (searchSpan * 0.45f).roundToInt())
            val outBands = ArrayList<SeamBandCut>(bandCount)
            val initialAnchor = if (globalOffset == 0 || globalOffset == searchSpan - 1) rawAnchor else globalOffset
            var prevOffset = initialAnchor

            for (b in 0 until bandCount) {
                val (bs, be) = bandBounds[b]
                val bandH = (be - bs).coerceAtLeast(1)
                val counts = bandCounts[b]

                val scanEndRef = max(globalOffset, prevOffset).coerceIn(0, searchSpan - 1)
                val scanStartRef = min(globalOffset, prevOffset).coerceIn(0, searchSpan - 1)
                val neighborSideHasInk = if (neighborOnHighSide) {
                    var found = window.hasInkAfter
                    if (!found) {
                        for (i in scanStartRef until searchSpan) {
                            if (counts[i] >= 2) {
                                found = true
                                break
                            }
                        }
                    }
                    found
                } else {
                    var found = window.hasInkBefore
                    if (!found) {
                        for (i in 0..scanEndRef) {
                            if (counts[i] >= 2) {
                                found = true
                                break
                            }
                        }
                    }
                    found
                }

                val bandCut = if (!neighborSideHasInk) {
                    globalCut
                } else {
                    val chosenOff = pickBestSeamOffset(
                        counts = counts,
                        crossSpan = bandH,
                        anchorOffset = prevOffset,
                        hasInkBeforeWindow = window.hasInkBefore,
                        hasInkAfterWindow = window.hasInkAfter,
                        neighborOnHighSide = neighborOnHighSide
                    )
                    val safeOff = if (neighborOnHighSide) {
                        max(chosenOff, max(0, prevOffset - maxDrift))
                    } else {
                        min(chosenOff, min(searchSpan - 1, prevOffset + maxDrift))
                    }
                    prevOffset = safeOff
                    (window.axisStart + safeOff).coerceIn(window.axisStart, window.axisEnd)
                }

                outBands.add(SeamBandCut(bs, be, bandCut))
            }

            return globalCut to outBands
        }

        private fun isInkPixel(p: Int, bgR: Int, bgG: Int, bgB: Int, bgLum: Int): Boolean {
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val colorDist = abs(r - bgR) + abs(g - bgG) + abs(b - bgB)
            if (colorDist >= 75) return true
            val lum = (299 * r + 587 * g + 114 * b) / 1000
            return abs(lum - bgLum) >= 35
        }

        private fun minIntInRange(arr: IntArray, startInclusive: Int, endExclusive: Int): Int {
            var m = Int.MAX_VALUE
            for (k in startInclusive until endExclusive) {
                if (arr[k] < m) m = arr[k]
            }
            return m
        }

        private fun maxIntInRange(arr: IntArray, startInclusive: Int, endExclusive: Int): Int {
            var m = Int.MIN_VALUE
            for (k in startInclusive until endExclusive) {
                if (arr[k] > m) m = arr[k]
            }
            return m
        }

        private fun anyAtLeastInRange(arr: IntArray, startInclusive: Int, endExclusive: Int, minVal: Int): Boolean {
            for (k in startInclusive until endExclusive) {
                if (arr[k] >= minVal) return true
            }
            return false
        }

        private fun findDividerWallCutOffset(
            counts: IntArray,
            crossSpan: Int,
            anchorOffset: Int,
            hasInkBeforeWindow: Boolean,
            hasInkAfterWindow: Boolean,
            neighborOnHighSide: Boolean
        ): Int? {
            val n = counts.size
            if (n < 3 || crossSpan < 12) return null

            val wallThreshold = max(8, (crossSpan * DIVIDER_WALL_MIN_DENSITY).roundToInt())
            val neighborInkMin = max(3, crossSpan / 18)
            var bestCut: Int? = null
            var bestDist = Int.MAX_VALUE

            var i = 0
            while (i < n) {
                if (counts[i] >= wallThreshold) {
                    var j = i
                    while (j + 1 < n && counts[j + 1] >= wallThreshold) {
                        j++
                    }
                    val wallWidth = j - i + 1
                    if (wallWidth <= DIVIDER_WALL_MAX_THICKNESS_PX) {
                        val peakInk = maxIntInRange(counts, i, j + 1)
                        val targetMarginDrop = if (neighborOnHighSide) {
                            if (i > 0) minIntInRange(counts, max(0, i - 4), i) else Int.MAX_VALUE
                        } else {
                            if (j + 1 < n) minIntInRange(counts, j + 1, min(n, j + 5)) else Int.MAX_VALUE
                        }
                        val neighborHasContext = if (neighborOnHighSide) {
                            hasInkAfterWindow || (j + 1 < n && anyAtLeastInRange(counts, j + 1, n, neighborInkMin))
                        } else {
                            hasInkBeforeWindow || (i > 0 && anyAtLeastInRange(counts, 0, i, neighborInkMin))
                        }

                        if (neighborHasContext && targetMarginDrop <= (peakInk * 0.55f).roundToInt()) {
                            val cutIdx = if (neighborOnHighSide) {
                                var bestIdx = i - 1
                                var minVal = Int.MAX_VALUE
                                for (k in max(0, i - 3) until i) {
                                    if (counts[k] < minVal) {
                                        minVal = counts[k]
                                        bestIdx = k
                                    }
                                }
                                bestIdx.coerceIn(0, n - 1)
                            } else {
                                var bestIdx = j + 1
                                var minVal = Int.MAX_VALUE
                                for (k in (j + 1)..min(n - 1, j + 3)) {
                                    if (counts[k] < minVal) {
                                        minVal = counts[k]
                                        bestIdx = k
                                    }
                                }
                                bestIdx.coerceIn(0, n - 1)
                            }
                            val dist = abs(((i + j) / 2) - anchorOffset)
                            if (dist < bestDist) {
                                bestDist = dist
                                bestCut = cutIdx
                            }
                        }
                    }
                    i = j + 1
                } else {
                    i++
                }
            }
            return bestCut
        }

        private fun pickBestSeamOffset(
            counts: IntArray,
            crossSpan: Int,
            anchorOffset: Int,
            hasInkBeforeWindow: Boolean,
            hasInkAfterWindow: Boolean,
            neighborOnHighSide: Boolean
        ): Int {
            val n = counts.size
            if (n <= 1) return 0
            if (n == 2) return if (counts[0] <= counts[1]) 0 else 1

            val cleanMaxInk = max(1, crossSpan / 80)
            val substantialInk = max(3, crossSpan / 18)

            val prefixMax = IntArray(n)
            var pMax = 0
            for (i in 0 until n) {
                if (counts[i] > pMax) pMax = counts[i]
                prefixMax[i] = pMax
            }
            val suffixMax = IntArray(n)
            var sMax = 0
            for (i in n - 1 downTo 0) {
                if (counts[i] > sMax) sMax = counts[i]
                suffixMax[i] = sMax
            }

            data class CleanRun(
                val start: Int,
                val end: Int,
                val minInk: Int,
                val leftHasInk: Boolean,
                val rightHasInk: Boolean
            ) {
                val isInterior: Boolean get() = leftHasInk && rightHasInk
            }

            fun pickRunOffset(pool: List<CleanRun>): Int {
                val bestRun = pool.minBy { run ->
                    val width = run.end - run.start + 1
                    val center = (run.start + run.end) / 2
                    val dist = abs(center - anchorOffset)
                    run.minInk * 10_000 + (dist - min(width, 16) * 2)
                }
                val r0 = bestRun.start
                val r1 = bestRun.end
                var subStart = -1
                var bestSubStart = r0
                var bestSubEnd = r0
                for (k in r0..r1) {
                    if (counts[k] == bestRun.minInk) {
                        if (subStart < 0) subStart = k
                        if (k - subStart >= bestSubEnd - bestSubStart) {
                            bestSubStart = subStart
                            bestSubEnd = k
                        }
                    } else {
                        subStart = -1
                    }
                }
                return ((bestSubStart + bestSubEnd) / 2).coerceIn(0, n - 1)
            }

            val cleanRuns = ArrayList<CleanRun>()
            var idx = 0
            while (idx < n) {
                if (counts[idx] <= cleanMaxInk) {
                    var end = idx
                    var minInk = counts[idx]
                    while (end + 1 < n && counts[end + 1] <= cleanMaxInk) {
                        end++
                        if (counts[end] < minInk) minInk = counts[end]
                    }
                    val leftHasInk = (idx > 0 && prefixMax[idx - 1] >= substantialInk) || (idx == 0 && hasInkBeforeWindow)
                    val rightHasInk = (end + 1 < n && suffixMax[end + 1] >= substantialInk) || (end + 1 == n && hasInkAfterWindow)
                    cleanRuns.add(CleanRun(idx, end, minInk, leftHasInk, rightHasInk))
                    idx = end + 1
                } else {
                    idx++
                }
            }

            val interiorRuns = cleanRuns.filter { it.isInterior }
            if (interiorRuns.isNotEmpty()) {
                return pickRunOffset(interiorRuns)
            }

            // Before letting an outer-edge empty region win, check if a continuous balloon
            // divider wall separates neighbor-side text from target-side text.
            findDividerWallCutOffset(
                counts = counts,
                crossSpan = crossSpan,
                anchorOffset = anchorOffset,
                hasInkBeforeWindow = hasInkBeforeWindow,
                hasInkAfterWindow = hasInkAfterWindow,
                neighborOnHighSide = neighborOnHighSide
            )?.let { return it }

            // Only accept a non-interior edge gap when it is at least 3px wide and sits strictly on
            // the neighbor side of target's ink (never cut away target's column on a 1-2px border sliver).
            val neighborSideEdgeRuns = cleanRuns.filter { run ->
                val width = run.end - run.start + 1
                width >= 3 && if (neighborOnHighSide) run.leftHasInk && !run.rightHasInk else !run.leftHasInk && run.rightHasInk
            }
            if (neighborSideEdgeRuns.isNotEmpty()) {
                return pickRunOffset(neighborSideEdgeRuns)
            }

            val smoothed = IntArray(n)
            for (i in 0 until n) {
                val left = if (i > 0) counts[i - 1] else counts[0]
                val right = if (i + 1 < n) counts[i + 1] else counts[n - 1]
                smoothed[i] = left + counts[i] + right
            }

            var minRaw = Int.MAX_VALUE
            var minSmooth = Int.MAX_VALUE
            var anyTargetGuarded = false
            for (i in 0 until n) {
                val targetSideHasInk = if (neighborOnHighSide) {
                    hasInkBeforeWindow || prefixMax[i] >= substantialInk
                } else {
                    hasInkAfterWindow || suffixMax[i] >= substantialInk
                }
                if (targetSideHasInk) {
                    anyTargetGuarded = true
                    if (counts[i] < minRaw) minRaw = counts[i]
                    if (smoothed[i] < minSmooth) minSmooth = smoothed[i]
                }
            }
            if (!anyTargetGuarded) {
                for (i in 0 until n) {
                    if (counts[i] < minRaw) minRaw = counts[i]
                    if (smoothed[i] < minSmooth) minSmooth = smoothed[i]
                }
            }

            var bestIdx = anchorOffset.coerceIn(0, n - 1)
            var bestDist = Int.MAX_VALUE
            var bestScore = Int.MAX_VALUE
            for (i in 0 until n) {
                val targetSideHasInk = !anyTargetGuarded || if (neighborOnHighSide) {
                    hasInkBeforeWindow || prefixMax[i] >= substantialInk
                } else {
                    hasInkAfterWindow || suffixMax[i] >= substantialInk
                }
                val score = smoothed[i]
                if (targetSideHasInk && counts[i] <= minRaw + 1 && abs(score - minSmooth) <= 1) {
                    val dist = abs(i - anchorOffset)
                    if (score < bestScore || (score == bestScore && dist < bestDist)) {
                        bestIdx = i
                        bestDist = dist
                        bestScore = score
                    }
                }
            }
            return bestIdx
        }

        internal fun applyNeighborMasksAndTrim(
            pixels: IntArray,
            cropW: Int,
            cropH: Int,
            plan: NeighborCropPlan
        ): IntBox {
            if (!plan.hasNeighborInteractions || pixels.isEmpty() || cropW <= 2 || cropH <= 2) {
                return IntBox(0, 0, cropW, cropH)
            }

            val bgRgb = estimateBackgroundRgb(pixels, cropW, cropH, plan.targetCoreInCrop)
            val fillRects = ArrayList<IntBox>(plan.staticMasksInCrop.size + plan.overlapSplits.size * MAX_SEAM_BANDS)
            fillRects.addAll(plan.staticMasksInCrop)

            var trimLeft = 0
            var trimTop = 0
            var trimRight = cropW
            var trimBottom = cropH

            val minKeepW = max(MIN_TRIMMED_DIM_PX, (plan.targetCoreInCrop.width * MIN_RETAINED_RATIO).roundToInt())
            val minKeepH = max(MIN_TRIMMED_DIM_PX, (plan.targetCoreInCrop.height * MIN_RETAINED_RATIO).roundToInt())

            for (split in plan.overlapSplits) {
                val (globalCut, bandCuts) = computePiecewiseSeamCuts(
                    pixels = pixels,
                    cropW = cropW,
                    cropH = cropH,
                    bgRgb = bgRgb,
                    overlapBox = split.overlapInCrop,
                    splitVertically = split.splitVertically,
                    neighborOnHighSide = split.neighborOnHighSide
                )

                val nBox = split.neighborInCrop
                val oBox = split.overlapInCrop
                val minCut = bandCuts.minOfOrNull { it.cut } ?: globalCut
                val maxCut = bandCuts.maxOfOrNull { it.cut } ?: globalCut

                if (split.splitVertically) {
                    if (split.neighborOnHighSide) {
                        val trimmedEdge = if (split.trimCropEdge && maxCut - trimLeft >= minKeepW) {
                            trimRight = min(trimRight, maxCut)
                            maxCut
                        } else {
                            nBox.right
                        }
                        for (band in bandCuts) {
                            val fillRight = min(trimmedEdge, nBox.right)
                            if (fillRight > band.cut) {
                                fillRects.add(IntBox(band.cut, band.orthoStart, fillRight, band.orthoEnd))
                            }
                        }
                    } else {
                        val trimmedEdge = if (split.trimCropEdge && trimRight - minCut >= minKeepW) {
                            trimLeft = max(trimLeft, minCut)
                            minCut
                        } else {
                            nBox.left
                        }
                        for (band in bandCuts) {
                            val fillLeft = max(trimmedEdge, nBox.left)
                            if (band.cut > fillLeft) {
                                fillRects.add(IntBox(fillLeft, band.orthoStart, band.cut, band.orthoEnd))
                            }
                        }
                    }
                } else {
                    if (split.neighborOnHighSide) {
                        val trimmedEdge = if (split.trimCropEdge && maxCut - trimTop >= minKeepH) {
                            trimBottom = min(trimBottom, maxCut)
                            maxCut
                        } else {
                            nBox.bottom
                        }
                        for (band in bandCuts) {
                            val fillBottom = min(trimmedEdge, nBox.bottom)
                            if (fillBottom > band.cut) {
                                fillRects.add(IntBox(band.orthoStart, band.cut, band.orthoEnd, fillBottom))
                            }
                        }
                    } else {
                        val trimmedEdge = if (split.trimCropEdge && trimBottom - minCut >= minKeepH) {
                            trimTop = max(trimTop, minCut)
                            minCut
                        } else {
                            nBox.top
                        }
                        for (band in bandCuts) {
                            val fillTop = max(trimmedEdge, nBox.top)
                            if (band.cut > fillTop) {
                                fillRects.add(IntBox(band.orthoStart, fillTop, band.orthoEnd, band.cut))
                            }
                        }
                    }
                }
            }

            for (rect in fillRects) {
                val rx0 = rect.left.coerceIn(0, cropW)
                val ry0 = rect.top.coerceIn(0, cropH)
                val rx1 = rect.right.coerceIn(rx0, cropW)
                val ry1 = rect.bottom.coerceIn(ry0, cropH)
                for (y in ry0 until ry1) {
                    val rowOff = y * cropW
                    for (x in rx0 until rx1) {
                        pixels[rowOff + x] = bgRgb
                    }
                }
            }

            return if (trimRight - trimLeft >= 4 && trimBottom - trimTop >= 4) {
                IntBox(trimLeft, trimTop, trimRight, trimBottom)
            } else {
                IntBox(0, 0, cropW, cropH)
            }
        }
    }

    internal data class BlockCropResult(
        val bitmap: Bitmap,
        val cropRectInPage: IntBox?,
        val isMaskCacheEligible: Boolean
    )

    private fun collectNeighborLeafBoxes(
        neighborBlocks: List<TextBlock>,
        excludeIndex: Int = -1
    ): List<BoxF> {
        if (neighborBlocks.isEmpty()) return emptyList()
        val out = ArrayList<BoxF>(neighborBlocks.size)
        for (idx in neighborBlocks.indices) {
            if (idx == excludeIndex) continue
            val nb = neighborBlocks[idx]
            if (nb.isManualBounds || nb.lines.size <= 1 || nb.lines.all { it.isBlockLevel }) {
                val r = nb.mergedBoundingBox()
                out.add(BoxF(r.left, r.top, r.right, r.bottom))
            } else {
                for (line in nb.lines) {
                    val r = line.boundingRect()
                    out.add(BoxF(r.left, r.top, r.right, r.bottom))
                }
            }
        }
        return out
    }

    private fun collectTargetLeafBoxes(block: TextBlock, mergedRect: android.graphics.RectF): List<BoxF> {
        if (block.isManualBounds || block.lines.size <= 1 || block.lines.all { it.isBlockLevel }) {
            return listOf(BoxF(mergedRect.left, mergedRect.top, mergedRect.right, mergedRect.bottom))
        }
        return block.lines.map { line ->
            val r = line.boundingRect()
            BoxF(r.left, r.top, r.right, r.bottom)
        }
    }

    private fun applyNeighborPlanToBitmap(bitmap: Bitmap, plan: NeighborCropPlan): Bitmap {
        if (!plan.hasNeighborInteractions || bitmap.width <= 2 || bitmap.height <= 2) {
            return bitmap
        }
        val w = bitmap.width
        val h = bitmap.height
        val mutable = if (bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, true).also {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }

        val pixels = IntArray(w * h)
        mutable.getPixels(pixels, 0, w, 0, 0, w, h)
        val trimmed = applyNeighborMasksAndTrim(pixels, w, h, plan)
        mutable.setPixels(pixels, 0, w, 0, 0, w, h)

        if (trimmed.left == 0 && trimmed.top == 0 && trimmed.right == w && trimmed.bottom == h) {
            return mutable
        }

        val finalBmp = Bitmap.createBitmap(mutable, trimmed.left, trimmed.top, trimmed.width, trimmed.height)
        if (finalBmp !== mutable && !mutable.isRecycled) {
            mutable.recycle()
        }
        return finalBmp
    }

    private fun computeBlockPadding(width: Float, height: Float, estFontSize: Float): Pair<Int, Int> {
        val fontPad = (estFontSize * 0.35f).coerceAtMost(MAX_BLOCK_PAD)
        val relPadX = (width * 0.12f).coerceAtMost(MAX_BLOCK_PAD)
        val relPadY = (height * 0.10f).coerceAtMost(MAX_BLOCK_PAD)
        val targetPadX = max(6f, max(fontPad, relPadX))
        val targetPadY = max(8f, max(fontPad, relPadY))
        val padX = min(targetPadX, max(4f, width * 0.30f)).toInt()
        val padY = min(targetPadY, max(6f, height * 0.25f)).toInt()
        return padX to padY
    }

    fun cropBlock(
        image: Bitmap,
        block: TextBlock,
        neighborBlocks: List<TextBlock> = emptyList()
    ): Bitmap = cropBlockWithMeta(image, block, neighborBlocks, excludeIndex = -1).bitmap

    internal fun cropBlockWithMeta(
        image: Bitmap,
        block: TextBlock,
        allBlocks: List<TextBlock>,
        excludeIndex: Int
    ): BlockCropResult {
        if (abs(block.angle) > 1.0f) {
            val rotated = cropRotatedBlock(
                image,
                block,
                if (excludeIndex in allBlocks.indices) allBlocks.filterIndexed { idx, _ -> idx != excludeIndex } else allBlocks
            )
            return BlockCropResult(rotated, cropRectInPage = null, isMaskCacheEligible = false)
        }

        val rect = block.mergedBoundingBox()
        val estFontSize = if (block.lines.isNotEmpty()) {
            var sum = 0f
            for (line in block.lines) sum += line.estimateSingleLineThickness()
            sum / block.lines.size
        } else {
            min(rect.width(), rect.height()) / max(1, block.lines.size)
        }

        val (padX, padY) = computeBlockPadding(rect.width(), rect.height(), estFontSize)

        val targetBox = BoxF(rect.left, rect.top, rect.right, rect.bottom)
        val targetLines = collectTargetLeafBoxes(block, rect)
        val neighborBoxes = collectNeighborLeafBoxes(allBlocks, excludeIndex)

        val plan = buildNeighborCropPlan(
            target = targetBox,
            targetLines = targetLines,
            neighborRegions = neighborBoxes,
            padX = padX,
            padY = padY,
            imageWidth = image.width,
            imageHeight = image.height
        )

        val cropW = plan.cropBox.width
        val cropH = plan.cropBox.height
        if (cropW <= 2 || cropH <= 2) {
            return BlockCropResult(createWhiteEmptyCropBitmap(), cropRectInPage = null, isMaskCacheEligible = false)
        }

        if (!plan.hasNeighborInteractions) {
            val rawCrop = Bitmap.createBitmap(image, plan.cropBox.left, plan.cropBox.top, cropW, cropH)
            return BlockCropResult(
                bitmap = rawCrop,
                cropRectInPage = plan.cropBox,
                isMaskCacheEligible = true
            )
        }

        // Fast single-allocation neighbor mask & trim directly from source image pixels
        val pixels = IntArray(cropW * cropH)
        image.getPixels(pixels, 0, cropW, plan.cropBox.left, plan.cropBox.top, cropW, cropH)
        val trimmed = applyNeighborMasksAndTrim(pixels, cropW, cropH, plan)
        val offset = trimmed.top * cropW + trimmed.left
        val finalBmp = Bitmap.createBitmap(pixels, offset, cropW, trimmed.width, trimmed.height, Bitmap.Config.ARGB_8888)
        return BlockCropResult(
            bitmap = finalBmp,
            cropRectInPage = null,
            isMaskCacheEligible = false
        )
    }

    fun cropLine(image: Bitmap, quad: Quadrilateral): Bitmap {
        if (abs(quad.angle) > 1.0f) {
            return cropRotatedLine(image, quad)
        }

        val rect = quad.boundingRect()
        val isVertical = quad.isVertical || (rect.height() > rect.width())
        val fontSize = min(rect.width(), rect.height())

        // Direction-aware padding:
        // - Along text flow (Y for vertical, X for horizontal): generous padding (at least 16px or 35% font size)
        //   so edge characters and punctuation marks are never clipped.
        // - Perpendicular to flow (X for vertical, Y for horizontal): tight padding (2-4px max)
        //   so adjacent columns or lines are NEVER captured into the crop.
        val padX: Int
        val padY: Int
        if (isVertical) {
            padX = max(2, min(4, (fontSize * 0.08f).toInt()))
            padY = max(16, (fontSize * 0.35f).toInt())
        } else {
            padX = max(16, (fontSize * 0.35f).toInt())
            padY = max(2, min(4, (fontSize * 0.08f).toInt()))
        }

        val minX = max(0, rect.left.toInt() - padX)
        val minY = max(0, rect.top.toInt() - padY)
        val maxX = min(image.width, rect.right.toInt() + padX)
        val maxY = min(image.height, rect.bottom.toInt() + padY)

        val cropW = maxX - minX
        val cropH = maxY - minY
        if (cropW <= 2 || cropH <= 2) {
            return createWhiteEmptyCropBitmap()
        }

        return Bitmap.createBitmap(image, minX, minY, cropW, cropH)
    }

    private fun cropRotatedBlock(
        image: Bitmap,
        block: TextBlock,
        neighborBlocks: List<TextBlock> = emptyList()
    ): Bitmap {
        val (u, v) = Quadrilateral.localAxes(block.angle)
        fun projectPts(pts: List<android.graphics.PointF>): BoxF {
            var pMinU = Float.MAX_VALUE
            var pMaxU = -Float.MAX_VALUE
            var pMinV = Float.MAX_VALUE
            var pMaxV = -Float.MAX_VALUE
            for (pt in pts) {
                val pu = pt.x * u.x + pt.y * u.y
                val pv = pt.x * v.x + pt.y * v.y
                pMinU = min(pMinU, pu)
                pMaxU = max(pMaxU, pu)
                pMinV = min(pMinV, pv)
                pMaxV = max(pMaxV, pv)
            }
            return BoxF(pMinU, pMinV, pMaxU, pMaxV)
        }

        fun boxCorners(b: android.graphics.RectF): List<android.graphics.PointF> {
            return listOf(
                android.graphics.PointF(b.left, b.top),
                android.graphics.PointF(b.right, b.top),
                android.graphics.PointF(b.right, b.bottom),
                android.graphics.PointF(b.left, b.bottom)
            )
        }

        val targetUv = if (!block.isManualBounds && block.lines.isNotEmpty()) {
            projectPts(block.lines.flatMap { it.pts })
        } else {
            val b = block.boundingBox
            val cx = b.centerX()
            val cy = b.centerY()
            val hw = b.width() * 0.5f
            val hh = b.height() * 0.5f
            projectPts(
                listOf(
                    android.graphics.PointF(cx - hw * u.x - hh * v.x, cy - hw * u.y - hh * v.y),
                    android.graphics.PointF(cx + hw * u.x - hh * v.x, cy + hw * u.y - hh * v.y),
                    android.graphics.PointF(cx + hw * u.x + hh * v.x, cy + hw * u.y + hh * v.y),
                    android.graphics.PointF(cx - hw * u.x + hh * v.x, cy - hw * u.y + hh * v.y)
                )
            )
        }

        val wLocal = max(1f, targetUv.width)
        val hLocal = max(1f, targetUv.height)
        val estFontSize = if (block.lines.isNotEmpty()) {
            block.lines.map { it.estimateSingleLineThickness() }.average().toFloat()
        } else {
            min(wLocal, hLocal) / max(1, block.lines.size)
        }

        val (padX, padY) = computeBlockPadding(wLocal, hLocal, estFontSize)
        val originU = targetUv.left - padX.toFloat()
        val originV = targetUv.top - padY.toFloat()
        val canvasW = max(1, ceil((wLocal + 2f * padX).toDouble()).toInt())
        val canvasH = max(1, ceil((hLocal + 2f * padY).toDouble()).toInt())

        fun shiftBox(b: BoxF): BoxF = BoxF(b.left - originU, b.top - originV, b.right - originU, b.bottom - originV)

        val shiftedTarget = shiftBox(targetUv)
        val shiftedLines = if (block.isManualBounds || block.lines.size <= 1 || block.lines.all { it.isBlockLevel }) {
            listOf(shiftedTarget)
        } else {
            block.lines.map { shiftBox(projectPts(it.pts)) }
        }
        val shiftedNeighbors = ArrayList<BoxF>(neighborBlocks.size)
        for (nb in neighborBlocks) {
            if (nb.isManualBounds || nb.lines.size <= 1 || nb.lines.all { it.isBlockLevel }) {
                val pts = if (nb.lines.isNotEmpty() && !nb.isManualBounds) {
                    nb.lines.flatMap { it.pts }
                } else {
                    boxCorners(nb.boundingBox)
                }
                shiftedNeighbors.add(shiftBox(projectPts(pts)))
            } else {
                for (line in nb.lines) {
                    shiftedNeighbors.add(shiftBox(projectPts(line.pts)))
                }
            }
        }

        val plan = buildNeighborCropPlan(
            target = shiftedTarget,
            targetLines = shiftedLines,
            neighborRegions = shiftedNeighbors,
            padX = padX,
            padY = padY,
            imageWidth = canvasW,
            imageHeight = canvasH
        )

        val u0 = originU + plan.cropBox.left
        val u1 = originU + plan.cropBox.right
        val v0 = originV + plan.cropBox.top
        val v1 = originV + plan.cropBox.bottom

        val outW = (u1 - u0).roundToInt()
        val outH = (v1 - v0).roundToInt()
        if (outW <= 2 || outH <= 2) {
            return createWhiteEmptyCropBitmap()
        }

        fun toWorld(coordU: Float, coordV: Float): Point {
            return Point(
                (coordU * u.x + coordV * v.x).toDouble(),
                (coordU * u.y + coordV * v.y).toDouble()
            )
        }

        val quadPts = listOf(
            toWorld(u0, v0),
            toWorld(u1, v0),
            toWorld(u1, v1),
            toWorld(u0, v1)
        )
        val warped = warpQuadToWhitePaddedBitmap(image, quadPts, outW, outH)
        if (!plan.hasNeighborInteractions) return warped

        val scaleX = warped.width.toFloat() / max(1, plan.cropBox.width).toFloat()
        val scaleY = warped.height.toFloat() / max(1, plan.cropBox.height).toFloat()
        val scaledPlan = if (abs(scaleX - 1f) < 1e-3f && abs(scaleY - 1f) < 1e-3f) {
            plan
        } else {
            fun scaleBox(b: IntBox) = IntBox(
                (b.left * scaleX).roundToInt(),
                (b.top * scaleY).roundToInt(),
                (b.right * scaleX).roundToInt(),
                (b.bottom * scaleY).roundToInt()
            )
            NeighborCropPlan(
                cropBox = IntBox(0, 0, warped.width, warped.height),
                targetCoreInCrop = scaleBox(plan.targetCoreInCrop),
                staticMasksInCrop = plan.staticMasksInCrop.map(::scaleBox),
                overlapSplits = plan.overlapSplits.map { s ->
                    s.copy(
                        neighborInCrop = scaleBox(s.neighborInCrop),
                        overlapInCrop = scaleBox(s.overlapInCrop)
                    )
                }
            )
        }
        return applyNeighborPlanToBitmap(warped, scaledPlan)
    }

    private fun cropRotatedLine(image: Bitmap, quad: Quadrilateral): Bitmap {
        val pts = quad.pts
        val (fallbackU, fallbackV) = Quadrilateral.localAxes(quad.angle)
        val uxRaw = pts[1].x - pts[0].x
        val uyRaw = pts[1].y - pts[0].y
        val uLen = hypot(uxRaw.toDouble(), uyRaw.toDouble()).toFloat()
        val u = if (uLen > 1e-3f) android.graphics.PointF(uxRaw / uLen, uyRaw / uLen) else fallbackU

        val vxRaw = pts[3].x - pts[0].x
        val vyRaw = pts[3].y - pts[0].y
        val vLen = hypot(vxRaw.toDouble(), vyRaw.toDouble()).toFloat()
        val v = if (vLen > 1e-3f) android.graphics.PointF(vxRaw / vLen, vyRaw / vLen) else fallbackV

        val wLocal = max(1f, quad.localWidth())
        val hLocal = max(1f, quad.localHeight())
        val isVertical = quad.isVertical || (hLocal > wLocal)
        val fontSize = min(wLocal, hLocal)

        val padU: Float
        val padV: Float
        if (isVertical) {
            padU = max(2, min(4, (fontSize * 0.08f).toInt())).toFloat()
            padV = max(16, (fontSize * 0.35f).toInt()).toFloat()
        } else {
            padU = max(16, (fontSize * 0.35f).toInt()).toFloat()
            padV = max(2, min(4, (fontSize * 0.08f).toInt())).toFloat()
        }

        val outW = (wLocal + 2f * padU).roundToInt()
        val outH = (hLocal + 2f * padV).roundToInt()
        if (outW <= 2 || outH <= 2) {
            return createWhiteEmptyCropBitmap()
        }

        val p0 = Point((pts[0].x - u.x * padU - v.x * padV).toDouble(), (pts[0].y - u.y * padU - v.y * padV).toDouble())
        val p1 = Point((pts[1].x + u.x * padU - v.x * padV).toDouble(), (pts[1].y + u.y * padU - v.y * padV).toDouble())
        val p2 = Point((pts[2].x + u.x * padU + v.x * padV).toDouble(), (pts[2].y + u.y * padU + v.y * padV).toDouble())
        val p3 = Point((pts[3].x - u.x * padU + v.x * padV).toDouble(), (pts[3].y - u.y * padU + v.y * padV).toDouble())

        return warpQuadToWhitePaddedBitmap(image, listOf(p0, p1, p2, p3), outW, outH)
    }

    private fun warpQuadToWhitePaddedBitmap(
        image: Bitmap,
        quadPts: List<Point>,
        targetWidth: Int,
        targetHeight: Int
    ): Bitmap {
        val maxSide = 1536
        val downscale = if (max(targetWidth, targetHeight) > maxSide) {
            maxSide.toFloat() / max(targetWidth, targetHeight)
        } else 1f
        val outW = max(1, (targetWidth * downscale).roundToInt())
        val outH = max(1, (targetHeight * downscale).roundToInt())

        val minX = max(0, quadPts.minOf { it.x }.toInt())
        val minY = max(0, quadPts.minOf { it.y }.toInt())
        val maxX = min(image.width, quadPts.maxOf { it.x }.toInt() + 1)
        val maxY = min(image.height, quadPts.maxOf { it.y }.toInt() + 1)
        val cropW = maxX - minX
        val cropH = maxY - minY
        if (cropW <= 0 || cropH <= 0) {
            return createWhiteEmptyCropBitmap()
        }

        var roiBmp: Bitmap? = null
        var cropRoi: Mat? = null
        var srcMat: MatOfPoint2f? = null
        var dstMat: MatOfPoint2f? = null
        var transform: Mat? = null
        val warpedRgb = Mat()
        var rgbaMat: Mat? = null

        try {
            roiBmp = Bitmap.createBitmap(image, minX, minY, cropW, cropH)
            cropRoi = Mat().also {
                Utils.bitmapToMat(roiBmp, it)
                Imgproc.cvtColor(it, it, Imgproc.COLOR_RGBA2RGB)
            }

            val srcPoints = arrayOf(
                Point(quadPts[0].x - minX, quadPts[0].y - minY),
                Point(quadPts[1].x - minX, quadPts[1].y - minY),
                Point(quadPts[2].x - minX, quadPts[2].y - minY),
                Point(quadPts[3].x - minX, quadPts[3].y - minY)
            )
            val dstPoints = arrayOf(
                Point(0.0, 0.0),
                Point((outW - 1).toDouble(), 0.0),
                Point((outW - 1).toDouble(), (outH - 1).toDouble()),
                Point(0.0, (outH - 1).toDouble())
            )
            srcMat = MatOfPoint2f(*srcPoints)
            dstMat = MatOfPoint2f(*dstPoints)
            transform = Imgproc.getPerspectiveTransform(srcMat, dstMat)

            val interpolation = if (cropW > outW || cropH > outH) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR
            Imgproc.warpPerspective(
                cropRoi,
                warpedRgb,
                transform,
                Size(outW.toDouble(), outH.toDouble()),
                interpolation,
                Core.BORDER_CONSTANT,
                Scalar(255.0, 255.0, 255.0)
            )

            val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            rgbaMat = Mat()
            Imgproc.cvtColor(warpedRgb, rgbaMat, Imgproc.COLOR_RGB2RGBA)
            Utils.matToBitmap(rgbaMat, outBmp)
            return outBmp
        } finally {
            roiBmp?.takeIf { !it.isRecycled }?.recycle()
            cropRoi?.release()
            srcMat?.release()
            dstMat?.release()
            transform?.release()
            rgbaMat?.release()
            warpedRgb.release()
        }
    }

    private fun createWhiteEmptyCropBitmap(): Bitmap {
        val emptyBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        Canvas(emptyBmp).drawColor(Color.WHITE)
        return emptyBmp
    }
}
