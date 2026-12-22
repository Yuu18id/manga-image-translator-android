package com.yuu18id.mangatranslator.ui.theme

import androidx.compose.ui.geometry.Offset
import kotlin.math.max
import kotlin.math.min

/**
 * Shared viewport geometry helpers for pinch-to-zoom, centroid tracking, double-tap zoom,
 * pan clamping, and orientation/window resize adaptation across Reader and Translate viewers.
 */
internal fun fitViewportDimensions(
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): Pair<Float, Float> {
    if (containerW <= 0f || containerH <= 0f) return 0f to 0f
    if (imageW <= 0f || imageH <= 0f) return containerW to containerH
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
    val (fitW, fitH) = fitViewportDimensions(containerW, containerH, imageW, imageH)
    val maxX = max(0f, (fitW * scale - containerW) / 2f)
    val maxY = max(0f, (fitH * scale - containerH) / 2f)
    return Offset(
        x = offsetX.coerceIn(-maxX, maxX),
        y = offsetY.coerceIn(-maxY, maxY)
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
    val safeScale = currentScale.coerceAtLeast(1f)
    val newScale = (safeScale * zoomChange).coerceIn(1f, maxScale)
    if (newScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val centerX = containerW / 2f
    val centerY = containerH / 2f
    val scaleFactor = newScale / safeScale
    val unclampedX = (currentOffsetX - (centroid.x - centerX)) * scaleFactor + (centroid.x - centerX) + panChange.x
    val unclampedY = (currentOffsetY - (centroid.y - centerY)) * scaleFactor + (centroid.y - centerY) + panChange.y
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
    if (currentScale > 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val unclampedX = -(tapPosition.x - containerW / 2f) * (targetZoomScale - 1f)
    val unclampedY = -(tapPosition.y - containerH / 2f) * (targetZoomScale - 1f)
    val clamped = clampViewportOffset(unclampedX, unclampedY, targetZoomScale, containerW, containerH, imageW, imageH)
    return Triple(targetZoomScale, clamped.x, clamped.y)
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
    if (oldW <= 0f || oldH <= 0f || newW <= 0f || newH <= 0f) {
        return Triple(currentScale, currentOffsetX, currentOffsetY)
    }
    if (currentScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val (oldFitW, _) = fitViewportDimensions(oldW, oldH, imageW, imageH)
    val (newFitW, _) = fitViewportDimensions(newW, newH, imageW, imageH)
    if (oldFitW <= 0f || newFitW <= 0f) {
        return Triple(currentScale, currentOffsetX, currentOffsetY)
    }
    val prevRenderedW = oldFitW * currentScale
    val newScale = (prevRenderedW / newFitW).coerceIn(1f, maxScale)
    if (newScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val ratio = (newFitW * newScale) / prevRenderedW
    val clamped = clampViewportOffset(
        offsetX = currentOffsetX * ratio,
        offsetY = currentOffsetY * ratio,
        scale = newScale,
        containerW = newW,
        containerH = newH,
        imageW = imageW,
        imageH = imageH
    )
    return Triple(newScale, clamped.x, clamped.y)
}
