package com.yuu18id.mangatranslator.ui.theme

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Shared viewport geometry and gesture helpers for pinch-to-zoom, centroid tracking,
 * double-tap zoom, pan clamping, and resize adaptation across Reader and Translate viewers.
 */
private fun Float.finiteOrZero(): Float = if (isFinite()) this else 0f

private fun Offset.finiteOrFallback(fallback: Offset): Offset =
    if (isSpecified && x.isFinite() && y.isFinite()) this else fallback

internal fun fitViewportDimensions(
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): Pair<Float, Float> {
    if (!containerW.isFinite() || !containerH.isFinite() || containerW <= 0f || containerH <= 0f) {
        return 0f to 0f
    }
    if (!imageW.isFinite() || !imageH.isFinite() || imageW <= 0f || imageH <= 0f) {
        return containerW to containerH
    }
    val baseScale = min(containerW / imageW, containerH / imageH)
    return (imageW * baseScale) to (imageH * baseScale)
}

internal fun clampViewportOffset(
    offsetX: Float,
    offsetY: Float,
    scale: Float,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): Offset {
    if (!scale.isFinite() || !containerW.isFinite() || !containerH.isFinite() || containerW <= 0f || containerH <= 0f) {
        return Offset.Zero
    }
    val (fitW, fitH) = fitViewportDimensions(containerW, containerH, imageW, imageH)
    val maxX = max(0f, (fitW * scale - containerW) / 2f)
    val maxY = max(0f, (fitH * scale - containerH) / 2f)
    return Offset(
        x = offsetX.finiteOrZero().coerceIn(-maxX, maxX),
        y = offsetY.finiteOrZero().coerceIn(-maxY, maxY)
    )
}

internal fun computeViewportPinchTransform(
    currentScale: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
    zoomChange: Float,
    panChange: Offset,
    centroid: Offset,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float,
    maxScale: Float = 5f
): Triple<Float, Float, Float> {
    val safeScale = if (currentScale.isFinite()) currentScale.coerceIn(1f, maxScale) else 1f
    val safeOffsetX = currentOffsetX.finiteOrZero()
    val safeOffsetY = currentOffsetY.finiteOrZero()
    if (!containerW.isFinite() || !containerH.isFinite() || containerW <= 0f || containerH <= 0f) {
        return if (safeScale <= 1.01f) Triple(1f, 0f, 0f) else Triple(safeScale, safeOffsetX, safeOffsetY)
    }
    val safeZoom = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
    val newScale = (safeScale * safeZoom).coerceIn(1f, maxScale)
    if (newScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val centerX = containerW / 2f
    val centerY = containerH / 2f
    val safeCentroid = centroid.finiteOrFallback(Offset(centerX, centerY))
    val safePan = panChange.finiteOrFallback(Offset.Zero)
    val scaleFactor = newScale / safeScale
    val unclampedX = (safeOffsetX - (safeCentroid.x - centerX)) * scaleFactor + (safeCentroid.x - centerX) + safePan.x
    val unclampedY = (safeOffsetY - (safeCentroid.y - centerY)) * scaleFactor + (safeCentroid.y - centerY) + safePan.y
    val clamped = clampViewportOffset(unclampedX, unclampedY, newScale, containerW, containerH, imageW, imageH)
    return Triple(newScale, clamped.x, clamped.y)
}

internal fun computeViewportDoubleTapTransform(
    currentScale: Float,
    tapPosition: Offset,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float,
    targetZoomScale: Float = 2.5f
): Triple<Float, Float, Float> {
    val safeScale = if (currentScale.isFinite()) currentScale else 1f
    if (safeScale > 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val safeTargetScale = if (targetZoomScale.isFinite()) targetZoomScale.coerceAtLeast(1f) else 2.5f
    if (!containerW.isFinite() || !containerH.isFinite() || containerW <= 0f || containerH <= 0f) {
        return Triple(safeTargetScale, 0f, 0f)
    }
    val safeTap = tapPosition.finiteOrFallback(Offset(containerW / 2f, containerH / 2f))
    val unclampedX = -(safeTap.x - containerW / 2f) * (safeTargetScale - 1f)
    val unclampedY = -(safeTap.y - containerH / 2f) * (safeTargetScale - 1f)
    val clamped = clampViewportOffset(unclampedX, unclampedY, safeTargetScale, containerW, containerH, imageW, imageH)
    return Triple(safeTargetScale, clamped.x, clamped.y)
}

internal fun adjustViewportTransformForResize(
    currentScale: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
    oldW: Float,
    oldH: Float,
    newW: Float,
    newH: Float,
    imageW: Float,
    imageH: Float,
    maxScale: Float = 5f
): Triple<Float, Float, Float> {
    val safeScale = if (currentScale.isFinite()) currentScale.coerceIn(1f, maxScale) else 1f
    val safeOffsetX = currentOffsetX.finiteOrZero()
    val safeOffsetY = currentOffsetY.finiteOrZero()
    if (!oldW.isFinite() || !oldH.isFinite() || !newW.isFinite() || !newH.isFinite() ||
        oldW <= 0f || oldH <= 0f || newW <= 0f || newH <= 0f
    ) {
        return if (safeScale <= 1.01f) Triple(1f, 0f, 0f) else Triple(safeScale, safeOffsetX, safeOffsetY)
    }
    if (safeScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val (oldFitW, _) = fitViewportDimensions(oldW, oldH, imageW, imageH)
    val (newFitW, _) = fitViewportDimensions(newW, newH, imageW, imageH)
    if (oldFitW <= 0f || newFitW <= 0f) {
        return Triple(safeScale, safeOffsetX, safeOffsetY)
    }
    val prevRenderedW = oldFitW * safeScale
    val newScale = (prevRenderedW / newFitW).coerceIn(1f, maxScale)
    if (newScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val ratio = (newFitW * newScale) / prevRenderedW
    val clamped = clampViewportOffset(
        offsetX = safeOffsetX * ratio,
        offsetY = safeOffsetY * ratio,
        scale = newScale,
        containerW = newW,
        containerH = newH,
        imageW = imageW,
        imageH = imageH
    )
    return Triple(newScale, clamped.x, clamped.y)
}

internal suspend fun PointerInputScope.detectViewportPinchPanGestures(
    canHandle: () -> Boolean = { true },
    scaleProvider: () -> Float,
    offsetXProvider: () -> Float,
    offsetYProvider: () -> Float,
    containerSizeProvider: () -> IntSize,
    imageSizeProvider: () -> Size?,
    onTransformChange: (Float, Float, Float) -> Unit
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var isPinchActive = false
        while (true) {
            val event = awaitPointerEvent()
            val pressedCount = event.changes.count { it.pressed }
            // Exit before calculating centroid on UP so Offset.Unspecified (NaN) never reaches translationX/Y.
            if (pressedCount == 0) break
            if (!canHandle()) continue

            val canceled = event.changes.any { it.isConsumed }
            val imageSize = imageSizeProvider()
            if (!canceled && imageSize != null) {
                val zoomChange = event.calculateZoom()
                val panChange = event.calculatePan()

                if (!isPinchActive && (pressedCount > 1 || abs(zoomChange - 1f) > 0.01f)) {
                    isPinchActive = true
                }

                val currentScale = scaleProvider()
                val shouldHandle = pressedCount > 1 || isPinchActive || currentScale > 1.01f
                if (shouldHandle) {
                    val containerSize = containerSizeProvider()
                    val (nextScale, nextX, nextY) = computeViewportPinchTransform(
                        currentScale = currentScale,
                        currentOffsetX = offsetXProvider(),
                        currentOffsetY = offsetYProvider(),
                        zoomChange = zoomChange,
                        panChange = panChange,
                        centroid = event.calculateCentroid(useCurrent = false),
                        containerW = containerSize.width.toFloat(),
                        containerH = containerSize.height.toFloat(),
                        imageW = imageSize.width,
                        imageH = imageSize.height
                    )
                    onTransformChange(nextScale, nextX, nextY)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            }
        }
    }
}
