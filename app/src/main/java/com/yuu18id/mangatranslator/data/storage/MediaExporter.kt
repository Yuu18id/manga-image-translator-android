package com.yuu18id.mangatranslator.data.storage

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class ExportImageRequest(
    val sourceFilePath: String,
    val fileName: String,
    val subFolder: String? = null
)

sealed interface MediaExportOutcome {
    data class Success(val exportedCount: Int) : MediaExportOutcome
    data class NeedsConsent(val intentSender: IntentSender) : MediaExportOutcome
    data object ReadPermissionRequired : MediaExportOutcome
    data object OverwriteBlockedByProtectedFile : MediaExportOutcome
    data class Failure(val message: String) : MediaExportOutcome
}

private class DuplicateFileRenameException(fileName: String) :
    IllegalStateException("Existing file blocked overwrite without permission: $fileName")

interface MediaExportGateway {
    suspend fun exportRequests(requests: List<ExportImageRequest>): MediaExportOutcome
}

@Singleton
class MediaExporter @Inject constructor(
    @ApplicationContext private val context: Context
) : MediaExportGateway {

    internal data class MediaStoreImageRecord(
        val id: Long,
        val displayName: String,
        val relativePath: String,
        val mimeType: String?,
        val isPending: Boolean,
        val mediaType: Int = MEDIA_TYPE_IMAGE_COMPAT
    ) {
        val uri: Uri
            get() = ContentUris.withAppendedId(
                if (mediaType == MEDIA_TYPE_IMAGE_COMPAT) {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Files.getContentUri(MEDIASTORE_EXTERNAL_VOLUME)
                },
                id
            )
    }

    private data class ResolvedExportItem(
        val sourceFile: File,
        val relativeSubPath: String,
        val sanitizedFileName: String,
        val mimeType: String
    ) {
        val lookupKey: Pair<String, String>
            get() = normalizePathKey(relativeSubPath, sanitizedFileName)
    }

    override suspend fun exportRequests(requests: List<ExportImageRequest>): MediaExportOutcome = withContext(Dispatchers.IO) {
        if (requests.isEmpty()) {
            return@withContext MediaExportOutcome.Failure("No images to export")
        }

        val resolvedItems = requests.mapNotNull { req ->
            val file = File(req.sourceFilePath)
            if (!file.exists() || file.length() == 0L) {
                null
            } else {
                val relativeSubPath = normalizeRelativePath(req.subFolder)
                val sanitizedFileName = sanitizeFileName(req.fileName, req.sourceFilePath)
                ResolvedExportItem(
                    sourceFile = file,
                    relativeSubPath = relativeSubPath,
                    sanitizedFileName = sanitizedFileName,
                    mimeType = resolveMimeType(sanitizedFileName)
                )
            }
        }
        if (resolvedItems.isEmpty()) {
            return@withContext MediaExportOutcome.Failure("Source image files were not found")
        }

        return@withContext try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                exportRequestsScopedStorage(resolvedItems)
            } else {
                exportRequestsLegacy(resolvedItems)
            }
        } catch (e: Exception) {
            MediaExportOutcome.Failure(e.message ?: "Failed to save images")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportRequestsScopedStorage(items: List<ResolvedExportItem>): MediaExportOutcome {
        val resolver = context.contentResolver
        val existingByKey = queryMangaTranslatorImages(resolver)
            .groupBy { normalizePathKey(it.relativePath, it.displayName) }

        val unwritableMediaUris = LinkedHashSet<Uri>()
        var firstRecoverableSender: IntentSender? = null
        var blockedNonMediaFile = false

        for (item in items) {
            val matches = existingByKey[item.lookupKey].orEmpty()
            for (record in matches) {
                if (record.isPending) {
                    // Best-effort cleanup of stale pending rows left by interrupted exports.
                    runCatching { resolver.delete(record.uri, null, null) }
                    continue
                }
                if (!canWriteExistingUri(resolver, record.uri)) {
                    if (record.mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) {
                        unwritableMediaUris.add(record.uri)
                        if (firstRecoverableSender == null && Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                            firstRecoverableSender = extractRecoverableSender(resolver, record.uri)
                        }
                    } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                        val sender = extractRecoverableSender(resolver, record.uri)
                        if (sender != null) {
                            if (firstRecoverableSender == null) firstRecoverableSender = sender
                            unwritableMediaUris.add(record.uri)
                        } else {
                            blockedNonMediaFile = true
                        }
                    } else {
                        // MediaStore.createWriteRequest only supports MEDIA_TYPE_IMAGE/VIDEO/AUDIO rows,
                        // not MEDIA_TYPE_NONE (e.g. external files inside a .nomedia directory).
                        blockedNonMediaFile = true
                    }
                }
            }
        }

        if (unwritableMediaUris.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val consentIntent = MediaStore.createWriteRequest(resolver, unwritableMediaUris.toList())
                return MediaExportOutcome.NeedsConsent(consentIntent.intentSender)
            } else if (firstRecoverableSender != null) {
                return MediaExportOutcome.NeedsConsent(firstRecoverableSender)
            }
        }

        var successCount = 0
        var lastError: String? = null
        var blockedByReadPermission = false
        val lastWrittenUriByKey = HashMap<Pair<String, String>, Uri>()

        for (item in items) {
            val previouslyWritten = lastWrittenUriByKey[item.lookupKey]
            if (previouslyWritten != null) {
                val res = overwriteExistingMediaStoreUri(resolver, previouslyWritten, item.sourceFile, item.mimeType)
                if (res.isSuccess) {
                    successCount++
                } else {
                    lastError = res.exceptionOrNull()?.message ?: lastError
                }
                continue
            }

            val matches = existingByKey[item.lookupKey].orEmpty()
            var consentedExistingUri: Uri? = null
            var canInsertCleanly = true

            for (record in matches) {
                val deletedRows = try {
                    resolver.delete(record.uri, null, null)
                } catch (_: SecurityException) {
                    -1
                }
                if (deletedRows <= 0 && !record.isPending) {
                    // Rows authorized via MediaStore.createWriteRequest cannot be deleted directly,
                    // so keep one existing URI and truncate/overwrite its bytes in place.
                    if (consentedExistingUri == null && canWriteExistingUri(resolver, record.uri)) {
                        consentedExistingUri = record.uri
                    }
                    canInsertCleanly = false
                }
            }

            val writeResult = if (consentedExistingUri != null) {
                overwriteExistingMediaStoreUri(resolver, consentedExistingUri, item.sourceFile, item.mimeType)
                    .map { consentedExistingUri }
            } else if (canInsertCleanly) {
                insertAndWriteMediaStoreImage(resolver, item)
            } else {
                // Non-owned file lacked write permission and could not be deleted or overwritten cleanly.
                Result.failure(SecurityException("Permission required to overwrite ${item.sanitizedFileName}"))
            }

            if (writeResult.isSuccess) {
                successCount++
                lastWrittenUriByKey[item.lookupKey] = writeResult.getOrThrow()
            } else {
                val err = writeResult.exceptionOrNull()
                if (err is DuplicateFileRenameException) {
                    blockedByReadPermission = true
                }
                lastError = err?.message ?: lastError
            }
        }

        return when {
            blockedByReadPermission -> {
                if (hasReadPermissionForExport(context)) {
                    MediaExportOutcome.OverwriteBlockedByProtectedFile
                } else {
                    MediaExportOutcome.ReadPermissionRequired
                }
            }
            blockedNonMediaFile && successCount == 0 -> MediaExportOutcome.OverwriteBlockedByProtectedFile
            successCount > 0 -> MediaExportOutcome.Success(successCount)
            else -> MediaExportOutcome.Failure(lastError ?: "Failed to save images to storage")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryMangaTranslatorImages(resolver: ContentResolver): List<MediaStoreImageRecord> {
        // Query MediaStore.Files because .nomedia folders demote images from Images.Media to Files (media_type=0).
        val filesUri = MediaStore.Files.getContentUri(MEDIASTORE_EXTERNAL_VOLUME)
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.IS_PENDING
        )
        val selection = "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("$EXPORT_ROOT_FOLDER%")

        val cursor = queryScopedCollection(resolver, filesUri, projection, selection, selectionArgs)
            ?: queryScopedCollection(
                resolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.RELATIVE_PATH,
                    MediaStore.Images.Media.MIME_TYPE,
                    MediaStore.MediaColumns.IS_PENDING
                ),
                selection,
                selectionArgs
            )
            ?: return emptyList()

        val records = mutableListOf<MediaStoreImageRecord>()
        cursor.use { c ->
            val idIdx = c.getColumnIndex(MediaStore.Files.FileColumns._ID)
            val nameIdx = c.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val pathIdx = c.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
            val mimeIdx = c.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
            val mediaTypeIdx = c.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val pendingIdx = c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
            if (idIdx < 0 || nameIdx < 0 || pathIdx < 0) return emptyList()

            while (c.moveToNext()) {
                val id = c.getLong(idIdx)
                val name = c.getString(nameIdx) ?: continue
                val relPath = c.getString(pathIdx) ?: continue
                val mime = if (mimeIdx >= 0) c.getString(mimeIdx) else null
                val mediaType = if (mediaTypeIdx >= 0) {
                    c.getInt(mediaTypeIdx)
                } else {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                }
                val isPending = pendingIdx >= 0 && c.getInt(pendingIdx) != 0
                records.add(MediaStoreImageRecord(id, name, relPath, mime, isPending, mediaType))
            }
        }
        return records
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryScopedCollection(
        resolver: ContentResolver,
        collectionUri: Uri,
        projection: Array<String>,
        selection: String,
        selectionArgs: Array<String>
    ): android.database.Cursor? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bundleCursor = runCatching {
                val queryArgs = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_EXCLUDE)
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                }
                resolver.query(collectionUri, projection, queryArgs, null)
            }.getOrNull()
            if (bundleCursor != null) return bundleCursor
        }
        return runCatching {
            resolver.query(collectionUri, projection, selection, selectionArgs, null)
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun canWriteExistingUri(resolver: ContentResolver, uri: Uri): Boolean {
        if (context.checkUriPermission(
                uri,
                Process.myPid(),
                Process.myUid(),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return true
        }
        return try {
            resolver.openFileDescriptor(uri, "rw")?.use { }
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            // Dangling/missing file on disk or transient open issue: treat as deletable/replaceable later.
            true
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun extractRecoverableSender(resolver: ContentResolver, uri: Uri): IntentSender? {
        return try {
            resolver.openFileDescriptor(uri, "rw")?.use { }
            null
        } catch (rse: RecoverableSecurityException) {
            rse.userAction.actionIntent.intentSender
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun overwriteExistingMediaStoreUri(
        resolver: ContentResolver,
        targetUri: Uri,
        sourceFile: File,
        mimeType: String
    ): Result<Unit> {
        return try {
            val stream = runCatching { resolver.openOutputStream(targetUri, "wt") }.getOrNull()
            if (stream != null) {
                stream.use { out ->
                    if (out is FileOutputStream) {
                        runCatching { out.channel.truncate(0L) }
                    }
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out)
                    }
                }
            } else {
                resolver.openFileDescriptor(targetUri, "wt")?.use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).use { out ->
                        runCatching { out.channel.truncate(0L) }
                        FileInputStream(sourceFile).use { input ->
                            input.copyTo(out)
                        }
                    }
                } ?: return Result.failure(IllegalStateException("Failed to open output stream for Uri: $targetUri"))
            }
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                }
                resolver.update(targetUri, values, null, null)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun insertAndWriteMediaStoreImage(
        resolver: ContentResolver,
        item: ResolvedExportItem
    ): Result<Uri> {
        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, item.sanitizedFileName)
            put(MediaStore.Images.Media.MIME_TYPE, item.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${item.relativeSubPath}/")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            ?: return Result.failure(IllegalStateException("Failed to insert MediaStore record"))

        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(item.sourceFile).use { input ->
                    input.copyTo(out)
                }
            } ?: throw IllegalStateException("Failed to open output stream for Uri: $uri")

            contentValues.clear()
            contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, contentValues, null, null)

            // Guard against silent "(1).png" auto-renaming when read permission was denied for an existing external file.
            val actualName = queryDisplayName(resolver, uri)
            if (actualName != null && !actualName.equals(item.sanitizedFileName, ignoreCase = true)) {
                runCatching { resolver.delete(uri, null, null) }
                return Result.failure(DuplicateFileRenameException(item.sanitizedFileName))
            }
            Result.success(uri)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            Result.failure(e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return runCatching {
            resolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun exportRequestsLegacy(items: List<ResolvedExportItem>): MediaExportOutcome {
        val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val scannedPaths = mutableListOf<String>()
        val scannedMimes = mutableListOf<String>()
        var lastError: String? = null

        for (item in items) {
            try {
                val targetDir = File(picturesDir, item.relativeSubPath.removePrefix("Pictures/")).apply {
                    if (!exists()) mkdirs()
                }
                // Remove any existing file differing only in casing on case-insensitive volumes before rewriting.
                targetDir.listFiles()?.firstOrNull {
                    it.isFile && it.name.equals(item.sanitizedFileName, ignoreCase = true) && it.name != item.sanitizedFileName
                }?.delete()

                val destFile = File(targetDir, item.sanitizedFileName)
                if (destFile.canonicalFile.parentFile != targetDir.canonicalFile) {
                    lastError = "Invalid export destination path"
                    continue
                }
                FileInputStream(item.sourceFile).use { input ->
                    FileOutputStream(destFile, false).use { output ->
                        input.copyTo(output)
                    }
                }
                scannedPaths.add(destFile.absolutePath)
                scannedMimes.add(item.mimeType)
            } catch (e: Exception) {
                lastError = e.message ?: lastError
            }
        }

        if (scannedPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(
                context,
                scannedPaths.toTypedArray(),
                scannedMimes.toTypedArray(),
                null
            )
            return MediaExportOutcome.Success(scannedPaths.size)
        }
        return MediaExportOutcome.Failure(lastError ?: "Failed to save images to storage")
    }

    suspend fun exportImage(
        sourceFilePath: String,
        fileName: String,
        subFolder: String? = null
    ): Result<Uri> = withContext(Dispatchers.IO) {
        val file = File(sourceFilePath)
        if (!file.exists() || file.length() == 0L) {
            return@withContext Result.failure(IllegalArgumentException("Source file does not exist: $sourceFilePath"))
        }

        when (val outcome = exportRequests(listOf(ExportImageRequest(sourceFilePath, fileName, subFolder)))) {
            is MediaExportOutcome.Success -> {
                val relPath = normalizeRelativePath(subFolder)
                val sanitized = sanitizeFileName(fileName, sourceFilePath)
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    findMatchingRecords(
                        queryMangaTranslatorImages(context.contentResolver),
                        relPath,
                        sanitized
                    ).firstOrNull()?.uri ?: MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                } else {
                    @Suppress("DEPRECATION")
                    val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                    Uri.fromFile(File(File(picturesDir, relPath.removePrefix("Pictures/")), sanitized))
                }
                Result.success(uri)
            }
            is MediaExportOutcome.NeedsConsent -> Result.failure(
                SecurityException("Storage write permission consent required to replace existing file")
            )
            MediaExportOutcome.ReadPermissionRequired -> Result.failure(
                DuplicateFileRenameException(fileName)
            )
            MediaExportOutcome.OverwriteBlockedByProtectedFile -> Result.failure(
                SecurityException("Existing file in protected folder cannot be overwritten: $fileName")
            )
            is MediaExportOutcome.Failure -> Result.failure(IllegalStateException(outcome.message))
        }
    }

    suspend fun exportBatch(
        images: List<Pair<String, String>>, // Pair<sourceFilePath, fileName>
        subFolder: String? = null
    ): Int = withContext(Dispatchers.IO) {
        val requests = images.map { (sourcePath, fileName) ->
            ExportImageRequest(sourcePath, fileName, subFolder)
        }
        when (val outcome = exportRequests(requests)) {
            is MediaExportOutcome.Success -> outcome.exportedCount
            else -> 0
        }
    }

    companion object {
        const val EXPORT_ROOT_FOLDER = "Pictures/MangaTranslator"
        private const val MEDIASTORE_EXTERNAL_VOLUME = "external"
        private const val MEDIA_TYPE_IMAGE_COMPAT = 1

        @android.annotation.SuppressLint("InlinedApi")
        fun requiredExportPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> {
            return when {
                sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                )
                sdkInt >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
                sdkInt >= Build.VERSION_CODES.Q -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                else -> arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

        @android.annotation.SuppressLint("InlinedApi")
        fun requiredExportPermission(sdkInt: Int = Build.VERSION.SDK_INT): String {
            return when {
                sdkInt >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.READ_MEDIA_IMAGES
                sdkInt >= Build.VERSION_CODES.Q -> Manifest.permission.READ_EXTERNAL_STORAGE
                else -> Manifest.permission.WRITE_EXTERNAL_STORAGE
            }
        }

        @android.annotation.SuppressLint("InlinedApi")
        fun hasReadPermissionForExport(
            context: Context,
            sdkInt: Int = Build.VERSION.SDK_INT
        ): Boolean {
            val primaryGranted = ContextCompat.checkSelfPermission(
                context,
                requiredExportPermission(sdkInt)
            ) == PackageManager.PERMISSION_GRANTED
            if (primaryGranted) return true
            if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                return ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
            }
            return false
        }

        internal fun normalizeRelativePath(subFolder: String?): String {
            val sanitizedSubFolder = if (!subFolder.isNullOrBlank()) sanitizeFolderName(subFolder) else ""
            return if (sanitizedSubFolder.isNotEmpty()) {
                "$EXPORT_ROOT_FOLDER/$sanitizedSubFolder"
            } else {
                EXPORT_ROOT_FOLDER
            }
        }

        internal fun normalizePathKey(relativePath: String, displayName: String): Pair<String, String> {
            return relativePath.trim().trimEnd('/').lowercase(Locale.ROOT) to
                displayName.trim().lowercase(Locale.ROOT)
        }

        internal fun findMatchingRecords(
            records: List<MediaStoreImageRecord>,
            targetRelativePath: String,
            targetFileName: String
        ): List<MediaStoreImageRecord> {
            val targetKey = normalizePathKey(targetRelativePath, targetFileName)
            return records.filter { record ->
                normalizePathKey(record.relativePath, record.displayName) == targetKey
            }
        }

        private fun resolveMimeType(fileName: String): String {
            return when {
                fileName.endsWith(".webp", ignoreCase = true) -> "image/webp"
                fileName.endsWith(".jpg", ignoreCase = true) || fileName.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
                else -> "image/png"
            }
        }

        fun formatBatchPageFileName(pageIndex: Int): String {
            val oneBased = (pageIndex + 1).coerceAtLeast(1)
            return String.format(Locale.US, "%03d", oneBased)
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
