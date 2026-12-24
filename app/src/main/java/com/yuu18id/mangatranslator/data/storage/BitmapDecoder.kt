package com.yuu18id.mangatranslator.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object BitmapDecoder {

    private const val WEBTOON_ASPECT_THRESHOLD = 2.2f
    private const val MAX_WEBTOON_LONG_SIDE = 8192

    /**
     * Computes target decode dimensions while preserving readability on tall webtoon strips:
     * - Standard pages (aspect <= 2.2): capped by [maxDim] on the longest side (e.g., 2048px).
     * - Tall/wide webtoon strips (aspect > 2.2): capped by total pixel budget (`maxDim * maxDim`)
     *   and [maxLongSide] so text bubbles remain legible for OCR instead of being crushed.
     */
    internal fun computeTargetSize(
        width: Int,
        height: Int,
        maxDim: Int = 2048,
        maxLongSide: Int = MAX_WEBTOON_LONG_SIDE
    ): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val longSide = max(width, height)
        val shortSide = min(width, height).coerceAtLeast(1)
        val aspect = longSide.toFloat() / shortSide.toFloat()

        val scale = if (aspect > WEBTOON_ASPECT_THRESHOLD) {
            val maxPixels = maxDim.toLong() * maxDim.toLong()
            val curPixels = width.toLong() * height.toLong()
            val areaScale = if (curPixels > maxPixels) {
                sqrt(maxPixels.toDouble() / curPixels.toDouble()).toFloat()
            } else {
                1f
            }
            val longCap = max(maxDim, maxLongSide)
            val longScale = if (longSide > longCap) longCap.toFloat() / longSide.toFloat() else 1f
            min(1f, min(areaScale, longScale))
        } else {
            if (longSide > maxDim) maxDim.toFloat() / longSide.toFloat() else 1f
        }

        if (scale >= 0.999f) return width to height
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }

    /**
     * Decodes a Bitmap from the given URI with pixel-budget downsampling and guaranteed 8-bit
     * sRGB `ARGB_8888` output so OpenCV `Utils.bitmapToMat` never crashes on 10/16-bit HDR images.
     */
    fun decodeFromUri(context: Context, uri: Uri, maxDim: Int = 2048): Bitmap {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                val (targetW, targetH) = computeTargetSize(info.size.width, info.size.height, maxDim)
                if (targetW != info.size.width || targetH != info.size.height) {
                    decoder.setTargetSize(targetW, targetH)
                }
            }
            if (decoded.config != Bitmap.Config.ARGB_8888) {
                val converted = decoded.copy(Bitmap.Config.ARGB_8888, true)
                if (converted != null) {
                    decoded.recycle()
                    converted
                } else {
                    decoded
                }
            } else {
                decoded
            }
        } else {
            // Android 8.0 - 8.1 (API 26-27) fallback
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            }

            val (targetW, targetH) = computeTargetSize(boundsOptions.outWidth, boundsOptions.outHeight, maxDim)
            var inSampleSize = 1
            if (boundsOptions.outHeight > targetH || boundsOptions.outWidth > targetW) {
                val halfHeight = boundsOptions.outHeight / 2
                val halfWidth = boundsOptions.outWidth / 2
                while ((halfHeight / inSampleSize) >= targetH && (halfWidth / inSampleSize) >= targetW) {
                    inSampleSize *= 2
                }
            }

            val decodeOptions = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                this.inMutable = true
                this.inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: throw IOException("Failed to open input stream for URI: $uri")

            if (decoded.width > targetW || decoded.height > targetH) {
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled != decoded) {
                    decoded.recycle()
                }
                scaled
            } else {
                decoded
            }
        }
    }
}
