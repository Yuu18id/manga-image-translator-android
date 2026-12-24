package com.yuu18id.mangatranslator.data.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.yuu18id.mangatranslator.service.BatchTranslationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * High-performance flat (non-recursive) Storage Access Framework (SAF) folder scanner.
 * Queries child documents in a single [android.content.ContentResolver] IPC pass rather than
 * using slow per-file `DocumentFile` queries, sorting matched raster images in natural page order.
 */
object SafImageFolderScanner {

    private const val DIR_MIME_TYPE = "vnd.android.document/directory"
    private const val SVG_MIME_TYPE = "image/svg+xml"
    private val GENERIC_MIME_TYPES = setOf("application/octet-stream", "binary/octet-stream")
    private val RASTER_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif")

    data class ScannedImageDocument(
        val uriString: String,
        val fileName: String
    )

    data class FolderScanResult(
        val folderName: String?,
        val images: List<ScannedImageDocument>
    )

    internal fun isSupportedImageDocument(displayName: String?, mimeType: String?): Boolean {
        val name = displayName?.trim().orEmpty()
        if (name.isEmpty()) return false
        if (name.startsWith(".") || name.startsWith("._") || name.equals("__MACOSX", ignoreCase = true)) {
            return false
        }

        val mime = mimeType?.trim()?.lowercase().orEmpty()
        if (mime == DIR_MIME_TYPE || mime == SVG_MIME_TYPE) {
            return false
        }
        if (mime.startsWith("image/")) {
            return true
        }
        if (mime.isEmpty() || mime in GENERIC_MIME_TYPES) {
            val dotIdx = name.lastIndexOf('.')
            if (dotIdx <= 0 || dotIdx == name.lastIndex) return false
            val ext = name.substring(dotIdx + 1).lowercase()
            return ext in RASTER_EXTENSIONS
        }
        return false
    }

    internal fun sanitizeFolderTitle(rawName: String?): String? {
        val candidate = rawName?.trim()?.trimEnd('/', '\\')?.trim().orEmpty()
        if (candidate.isEmpty()) return null
        if (candidate == "." || candidate == ".." || candidate.equals("primary", ignoreCase = true)) {
            return null
        }
        return candidate
    }

    internal fun extractFallbackFolderName(treeDocumentId: String?): String? {
        val raw = treeDocumentId?.trim()?.trimEnd('/', '\\').orEmpty()
        if (raw.isEmpty()) return null
        val afterColon = raw.substringAfterLast(':')
        if (!afterColon.contains('/') && !afterColon.contains('\\')) {
            // Avoid leaking synthetic numeric provider IDs (e.g. "msf:1042", "msd:98") as album titles
            val prefix = raw.substringBefore(':', "").lowercase()
            if ((prefix == "msf" || prefix == "msd" || prefix == "downloads") && afterColon.all { it.isDigit() }) {
                return null
            }
        }
        val tail = afterColon.substringAfterLast('/').substringAfterLast('\\')
        return sanitizeFolderTitle(tail)
    }

    suspend fun scanFolder(context: Context, treeUri: Uri): FolderScanResult = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Some external providers only grant temporary read permission
        } catch (_: IllegalArgumentException) {
            // Provider does not support persistable grants
        }

        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val treeDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val folderName = sanitizeFolderTitle(queryDocumentDisplayName(context, treeDocUri))
            ?: extractFallbackFolderName(treeDocId)

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        val matches = mutableListOf<ScannedImageDocument>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

            while (cursor.moveToNext()) {
                if (idCol == -1) continue
                val docId = cursor.getString(idCol) ?: continue
                val displayName = if (nameCol != -1) cursor.getString(nameCol) else null
                val mimeType = if (mimeCol != -1) cursor.getString(mimeCol) else null

                if (isSupportedImageDocument(displayName, mimeType)) {
                    val safeName = displayName?.trim().orEmpty()
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    matches.add(
                        ScannedImageDocument(
                            uriString = childUri.toString(),
                            fileName = safeName
                        )
                    )
                }
            }
        }

        val sorted = matches.sortedWith(
            BatchTranslationManager.Companion.NaturalOrderComparator { it.fileName }
        )
        FolderScanResult(folderName = folderName, images = sorted)
    }

    private fun queryDocumentDisplayName(context: Context, documentUri: Uri): String? {
        return try {
            context.contentResolver.query(
                documentUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (nameCol != -1 && cursor.moveToFirst()) {
                    cursor.getString(nameCol)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        }
    }
}
