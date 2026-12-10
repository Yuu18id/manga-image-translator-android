package com.yuu18id.mangatranslator.data.storage

import android.graphics.Bitmap
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Centralized utility for persisting and compressing Bitmaps.
 * Defaults to lossless PNG for full text/line-art fidelity, while retaining
 * platform-aware WebP helpers (Android 11+ WEBP_LOSSY vs legacy WEBP).
 */
object BitmapStorage {

    /**
     * Saves a [Bitmap] to [targetFile] as lossless PNG.
     * Ensures parent directories exist prior to writing.
     */
    fun saveToPng(bitmap: Bitmap, targetFile: File): File {
        return compressToFile(
            bitmap = bitmap,
            targetFile = targetFile,
            format = Bitmap.CompressFormat.PNG,
            quality = 100,
            formatLabel = "PNG"
        )
    }

    /**
     * Saves a [Bitmap] to [targetFile] as WebP with the specified [quality] (default 90).
     * Ensures parent directories exist prior to writing.
     */
    fun saveToWebp(bitmap: Bitmap, targetFile: File, quality: Int = 90): File {
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        return compressToFile(
            bitmap = bitmap,
            targetFile = targetFile,
            format = format,
            quality = quality,
            formatLabel = "WebP"
        )
    }

    private fun compressToFile(
        bitmap: Bitmap,
        targetFile: File,
        format: Bitmap.CompressFormat,
        quality: Int,
        formatLabel: String
    ): File {
        targetFile.parentFile?.let { dir ->
            if (!dir.exists()) dir.mkdirs()
        }

        FileOutputStream(targetFile).use { out ->
            val compressed = bitmap.compress(format, quality, out)
            if (!compressed) {
                throw IOException("Failed to compress bitmap to $formatLabel at ${targetFile.absolutePath}")
            }
        }
        return targetFile
    }
}
