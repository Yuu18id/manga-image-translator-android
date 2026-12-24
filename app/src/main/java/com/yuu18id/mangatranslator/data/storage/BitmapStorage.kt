package com.yuu18id.mangatranslator.data.storage

import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Centralized utility for persisting Bitmaps as lossless PNG for full text/line-art fidelity.
 */
object BitmapStorage {

    /**
     * Saves a [Bitmap] to [targetFile] as lossless PNG.
     * Ensures parent directories exist prior to writing.
     */
    fun saveToPng(bitmap: Bitmap, targetFile: File): File {
        targetFile.parentFile?.let { dir ->
            if (!dir.exists()) dir.mkdirs()
        }

        FileOutputStream(targetFile).use { out ->
            val compressed = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            if (!compressed) {
                throw IOException("Failed to compress bitmap to PNG at ${targetFile.absolutePath}")
            }
        }
        return targetFile
    }
}
