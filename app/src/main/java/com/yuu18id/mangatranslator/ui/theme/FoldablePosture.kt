package com.yuu18id.mangatranslator.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

@Immutable
sealed interface DevicePosture {
    data object Normal : DevicePosture

    data class Tabletop(
        val hingeTopDp: Dp,
        val hingeHeightDp: Dp,
        val isSeparating: Boolean
    ) : DevicePosture

    data class Book(
        val hingeLeftDp: Dp,
        val hingeWidthDp: Dp,
        val isSeparating: Boolean
    ) : DevicePosture
}

internal fun resolveDevicePostureFromHinge(
    isHalfOpened: Boolean,
    isHorizontalOrientation: Boolean,
    isSeparating: Boolean,
    hingeTopDp: Float,
    hingeLeftDp: Float,
    hingeHeightDp: Float,
    hingeWidthDp: Float
): DevicePosture {
    if (!isHalfOpened && !isSeparating) return DevicePosture.Normal
    return if (isHorizontalOrientation) {
        DevicePosture.Tabletop(
            hingeTopDp = hingeTopDp.coerceAtLeast(0f).dp,
            hingeHeightDp = hingeHeightDp.coerceAtLeast(0f).dp,
            isSeparating = isSeparating
        )
    } else {
        DevicePosture.Book(
            hingeLeftDp = hingeLeftDp.coerceAtLeast(0f).dp,
            hingeWidthDp = hingeWidthDp.coerceAtLeast(0f).dp,
            isSeparating = isSeparating
        )
    }
}

@Composable
internal fun rememberDevicePosture(): DevicePosture {
    val context = LocalContext.current
    val density = LocalDensity.current
    val activity = remember(context) { context.findHostingActivity() }

    val posture by produceState<DevicePosture>(initialValue = DevicePosture.Normal, key1 = activity, key2 = density) {
        if (activity == null) {
            value = DevicePosture.Normal
            return@produceState
        }
        runCatching {
            WindowInfoTracker.getOrCreate(activity)
                .windowLayoutInfo(activity)
                .collect { layoutInfo ->
                    val foldingFeature = layoutInfo.displayFeatures
                        .filterIsInstance<FoldingFeature>()
                        .firstOrNull()
                    if (foldingFeature == null) {
                        value = DevicePosture.Normal
                    } else {
                        val bounds = foldingFeature.bounds
                        value = resolveDevicePostureFromHinge(
                            isHalfOpened = foldingFeature.state == FoldingFeature.State.HALF_OPENED,
                            isHorizontalOrientation = foldingFeature.orientation == FoldingFeature.Orientation.HORIZONTAL,
                            isSeparating = foldingFeature.isSeparating,
                            hingeTopDp = bounds.top / density.density,
                            hingeLeftDp = bounds.left / density.density,
                            hingeHeightDp = bounds.height() / density.density,
                            hingeWidthDp = bounds.width() / density.density
                        )
                    }
                }
        }.onFailure {
            value = DevicePosture.Normal
        }
    }
    return posture
}

private tailrec fun Context.findHostingActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostingActivity()
    else -> null
}
