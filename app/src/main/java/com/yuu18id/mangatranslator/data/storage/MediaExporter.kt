package com.yuu18id.mangatranslator.data.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaExporter @Inject constructor(
    @ApplicationContext private val context: Context
) {

    suspend fun exportImage(
        sourceFilePath: String,
        fileName: String,
        subFolder: String? = null
    ): Result<Uri> = withContext(Dispatchers.IO) {
        val file = File(sourceFilePath)
        if (!file.exists() || file.length() == 0L) {
            return@withContext Result.failure(IllegalArgumentException("Source file does not exist: $sourceFilePath"))
        }

        try {
            val sanitizedSubFolder = if (!subFolder.isNullOrBlank()) sanitizeFolderName(subFolder) else ""
            val relativeSubPath = if (sanitizedSubFolder.isNotEmpty()) {
                "Pictures/MangaTranslator/$sanitizedSubFolder"
            } else {
                "Pictures/MangaTranslator"
            }

            val sanitizedFileName = sanitizeFileName(fileName, sourceFilePath)
            val mimeType = when {
                sanitizedFileName.endsWith(".webp", ignoreCase = true) -> "image/webp"
                sanitizedFileName.endsWith(".jpg", ignoreCase = true) || sanitizedFileName.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
                else -> "image/png"
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver

                // Delete any existing file with the same name in the same relative folder to avoid duplicate (1).png files
                val projection = arrayOf(MediaStore.Images.Media._ID)
                val selection = "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND (${MediaStore.Images.Media.RELATIVE_PATH} = ? OR ${MediaStore.Images.Media.RELATIVE_PATH} = ?)"
                val selectionArgs = arrayOf(sanitizedFileName, "$relativeSubPath/", relativeSubPath)
                try {
                    resolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        selection,
                        selectionArgs,
                        null
                    )?.use { cursor ->
                        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                        while (cursor.moveToNext()) {
                            val id = cursor.getLong(idColumn)
                            val deleteUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                            try {
                                resolver.delete(deleteUri, null, null)
                            } catch (_: Exception) {}
                        }
                    }
                } catch (_: Exception) {}

                val contentValues = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, sanitizedFileName)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "$relativeSubPath/")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }

                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                    ?: return@withContext Result.failure(IllegalStateException("Failed to insert MediaStore record"))

                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(file).use { input ->
                        input.copyTo(out)
                    }
                } ?: return@withContext Result.failure(IllegalStateException("Failed to open output stream for Uri: $uri"))

                contentValues.clear()
                contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)

                Result.success(uri)
            } else {
                // Legacy storage for Android 8.0 - 9.0 (API 26-28)
                val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                val targetDir = File(picturesDir, relativeSubPath.removePrefix("Pictures/")).apply {
                    if (!exists()) mkdirs()
                }
                val destFile = File(targetDir, sanitizedFileName)
                if (destFile.canonicalFile.parentFile != targetDir.canonicalFile) {
                    return@withContext Result.failure(SecurityException("Invalid export destination path"))
                }

                FileInputStream(file).use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                }

                android.media.MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )

                Result.success(Uri.fromFile(destFile))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun exportBatch(
        images: List<Pair<String, String>>, // Pair<sourceFilePath, fileName>
        subFolder: String? = null
    ): Int = withContext(Dispatchers.IO) {
        var successCount = 0
        for ((sourcePath, fileName) in images) {
            val result = exportImage(sourcePath, fileName, subFolder)
            if (result.isSuccess) {
                successCount++
            }
        }
        successCount
    }

    companion object {
        fun formatBatchPageFileName(pageIndex: Int): String {
            val oneBased = (pageIndex + 1).coerceAtLeast(1)
            return String.format(java.util.Locale.US, "%03d", oneBased)
        }

        fun sanitizeFolderName(name: String): String {
            val sanitized = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
            return if (sanitized.isEmpty() || sanitized.all { it == '.' }) "" else sanitized
        }

        fun sanitizeFileName(name: String, sourceFilePath: String? = null): String {
            val simpleName = File(name).name
            val sanitized = simpleName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
            val defaultExt = if (sourceFilePath?.endsWith(".webp", ignoreCase = true) == true) ".webp" else ".png"
            val baseName = if (sanitized.endsWith(".png", ignoreCase = true) || 
                sanitized.endsWith(".webp", ignoreCase = true) || 
                sanitized.endsWith(".jpg", ignoreCase = true) || 
                sanitized.endsWith(".jpeg", ignoreCase = true)) {
                sanitized
            } else {
                "$sanitized$defaultExt"
            }
            return if (baseName.isBlank() || baseName.startsWith(".")) {
                "translated_${System.currentTimeMillis()}$defaultExt"
            } else {
                baseName
            }
        }
    }
}
