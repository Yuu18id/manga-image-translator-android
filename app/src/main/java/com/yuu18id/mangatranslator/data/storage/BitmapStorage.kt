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
     * Saves a [Bitmap] to [targetFile] atomically as lossless PNG via a sibling `.tmp` file
     * so an interrupted write never corrupts an existing image on disk.
     */
    fun saveToPng(bitmap: Bitmap, targetFile: File): File {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }

        val tempFile = File(parent, "${targetFile.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tempFile).use { out ->
                val compressed = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                if (!compressed) {
                    throw IOException("Failed to compress bitmap to PNG at ${targetFile.absolutePath}")
                }
                out.flush()
            }
            if (!tempFile.renameTo(targetFile)) {
                if (targetFile.exists() && !targetFile.delete()) {
                    throw IOException("Failed to replace existing PNG at ${targetFile.absolutePath}")
                }
                if (!tempFile.renameTo(targetFile)) {
                    throw IOException("Failed to move temp PNG to ${targetFile.absolutePath}")
                }
            }
            return targetFile
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }
}
