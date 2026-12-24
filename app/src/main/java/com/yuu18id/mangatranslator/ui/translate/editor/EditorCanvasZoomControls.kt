package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
internal fun EditorZoomBadge(
    scaleProvider: () -> Float,
    visibleProvider: () -> Boolean,
    onResetZoom: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shouldShow by remember {
        derivedStateOf { visibleProvider() && scaleProvider() > 1.05f }
    }
    if (!shouldShow) return

    val labelTenths by remember {
        derivedStateOf { (scaleProvider() * 10f).roundToInt() }
    }
    Surface(
        onClick = onResetZoom,
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC1C1C1E),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = formatZoomBadgeLabel(labelTenths),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.action_close),
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

internal fun formatZoomBadgeLabel(tenthScale: Int): String {
    val safe = tenthScale.coerceAtLeast(0)
    val whole = safe / 10
    val frac = safe % 10
    return "$whole.$frac×"
}

internal fun computeDoubleTapZoom(
    currentScale: Float,
    tapPosition: Offset,
    canvasW: Float,
    canvasH: Float,
    fitWidth: Float,
    fitHeight: Float,
    targetZoomScale: Float = 2.5f
): Pair<Float, Offset> {
    val safeScale = if (currentScale.isFinite()) currentScale else 1.0f
    if (safeScale > 1.05f) {
        return 1.0f to Offset.Zero
    }
    val safeTargetScale = if (targetZoomScale.isFinite()) targetZoomScale.coerceAtLeast(1.0f) else 2.5f
    if (!canvasW.isFinite() || !canvasH.isFinite() || canvasW <= 0f || canvasH <= 0f) {
        return safeTargetScale to Offset.Zero
    }
    val center = Offset(canvasW / 2f, canvasH / 2f)
    val safeTap = if (tapPosition.isSpecified && tapPosition.x.isFinite() && tapPosition.y.isFinite()) {
        tapPosition
    } else {
        center
    }
    val tapFromCenter = safeTap - center
    val targetOffset = -tapFromCenter * (safeTargetScale - 1f)
    return safeTargetScale to clampCanvasOffset(
        off = targetOffset,
        scale = safeTargetScale,
        viewW = canvasW,
        viewH = canvasH,
        fitW = fitWidth,
        fitH = fitHeight
    )
}

internal fun maxEditorZoomScale(baseScale: Float): Float {
    // Target ~24 screen px per image px for precise brushwork across small crops and tall webtoons.
    return (24f / baseScale.coerceAtLeast(0.05f)).coerceIn(16.0f, 64.0f)
}

internal fun clampCanvasOffset(
    off: Offset,
    scale: Float,
    viewW: Float,
    viewH: Float,
    fitW: Float,
    fitH: Float
): Offset {
    if (!scale.isFinite() || !viewW.isFinite() || !viewH.isFinite() || !fitW.isFinite() || !fitH.isFinite() ||
        viewW <= 0f || viewH <= 0f
    ) {
        return Offset.Zero
    }
    val maxOffsetX = max(0f, (fitW * scale - viewW) / 2f)
    val maxOffsetY = max(0f, (fitH * scale - viewH) / 2f)
    val safeX = if (off.isSpecified && off.x.isFinite()) off.x else 0f
    val safeY = if (off.isSpecified && off.y.isFinite()) off.y else 0f
    return Offset(
        x = safeX.coerceIn(-maxOffsetX, maxOffsetX),
        y = safeY.coerceIn(-maxOffsetY, maxOffsetY)
    )
}

internal fun computePinchZoomPan(
    currentScale: Float,
    currentOffset: Offset,
    zoom: Float,
    pan: Offset,
    centroid: Offset,
    canvasW: Float,
    canvasH: Float,
    fitWidth: Float,
    fitHeight: Float,
    maxScale: Float
): Pair<Float, Offset> {
    val safeScale = if (currentScale.isFinite()) currentScale.coerceIn(1.0f, maxScale) else 1.0f
    val safeOffset = if (currentOffset.isSpecified && currentOffset.x.isFinite() && currentOffset.y.isFinite()) {
        currentOffset
    } else {
        Offset.Zero
    }
    if (!canvasW.isFinite() || !canvasH.isFinite() || canvasW <= 0f || canvasH <= 0f) {
        return safeScale to Offset.Zero
    }
    val safeZoom = if (zoom.isFinite() && zoom > 0f) zoom else 1.0f
    val newScale = (safeScale * safeZoom).coerceIn(1.0f, maxScale)
    if (newScale <= 1.001f) {
        return 1.0f to Offset.Zero
    }
    val center = Offset(canvasW / 2f, canvasH / 2f)
    val safeCentroid = if (centroid.isSpecified && centroid.x.isFinite() && centroid.y.isFinite()) centroid else center
    val safePan = if (pan.isSpecified && pan.x.isFinite() && pan.y.isFinite()) pan else Offset.Zero
    val centroidFromCenter = safeCentroid - center
    val scaleFactor = newScale / safeScale
    val unclamped = (safeOffset - centroidFromCenter) * scaleFactor + centroidFromCenter + safePan
    return newScale to clampCanvasOffset(unclamped, newScale, canvasW, canvasH, fitWidth, fitHeight)
}

/**
 * Keeps zoomed display magnification and viewport-center focal coordinates stable when
 * editor chrome (`topBar` / `bottomBar` in `Scaffold`) resizes the canvas viewport.
 */
internal fun adjustZoomPanForViewportResize(
    currentScale: Float,
    currentOffset: Offset,
    oldCanvasW: Float,
    oldCanvasH: Float,
    newCanvasW: Float,
    newCanvasH: Float,
    imageWidth: Float,
    imageHeight: Float
): Pair<Float, Offset> {
    if (oldCanvasW <= 0f || oldCanvasH <= 0f ||
        newCanvasW <= 0f || newCanvasH <= 0f ||
        imageWidth <= 0f || imageHeight <= 0f
    ) {
        return currentScale to currentOffset
    }
    if (currentScale <= 1.001f) {
        return 1.0f to Offset.Zero
    }
    val oldBaseScale = min(oldCanvasW / imageWidth, oldCanvasH / imageHeight)
    val newBaseScale = min(newCanvasW / imageWidth, newCanvasH / imageHeight)
    if (oldBaseScale <= 0f || newBaseScale <= 0f) {
        return currentScale to currentOffset
    }

    val prevDisplayScale = oldBaseScale * currentScale
    val maxScale = maxEditorZoomScale(newBaseScale)
    val newScale = (prevDisplayScale / newBaseScale).coerceIn(1.0f, maxScale)
    val newDisplayScale = newBaseScale * newScale
    val offsetRatio = newDisplayScale / prevDisplayScale
    val scaledOffset = Offset(currentOffset.x * offsetRatio, currentOffset.y * offsetRatio)
    val newFitWidth = imageWidth * newBaseScale
    val newFitHeight = imageHeight * newBaseScale
    val clampedOffset = clampCanvasOffset(
        off = scaledOffset,
        scale = newScale,
        viewW = newCanvasW,
        viewH = newCanvasH,
        fitW = newFitWidth,
        fitH = newFitHeight
    )
    return newScale to clampedOffset
}
