package com.yuu18id.mangatranslator.data.rendering

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.yuu18id.mangatranslator.di.ApplicationScope
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.ImportedFontInfo
import com.yuu18id.mangatranslator.domain.model.Language
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FontManager @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val backgroundScope: CoroutineScope
) {
    constructor(context: Context) : this(
        context = context,
        backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    )
    companion object {
        private const val TAG = "FontManager"
        private const val CUSTOM_FONTS_DIR = "custom_fonts"
        private const val MAX_FONT_FILE_BYTES = 25L * 1024L * 1024L
        internal const val MANGO_FALLBACK_ASSET_PATH = "fonts/YourHighschoolCrush-Regular.otf"
        private val CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)
        private val SUPPORTED_FONT_EXTENSIONS = setOf("ttf", "otf")
        private val FILENAME_SANITIZE_REGEX = Regex("[\\\\/:*?\"<>|\\s]+")

        private data class TypefaceCacheKey(
            val hasCustomFont: Boolean,
            val importedFontId: String?,
            val isCjk: Boolean,
            val fontFamily: CustomFontFamily,
            val fontStyle: CustomFontStyle
        )

        internal fun assetPathFor(fontFamily: CustomFontFamily): String? = when (fontFamily) {
            CustomFontFamily.SYSTEM_DEFAULT -> null
            CustomFontFamily.MANGO -> "fonts/Mango.otf"
        }

        internal fun sanitizeFontFileName(rawName: String): String {
            val base = rawName.trim()
                .replace(FILENAME_SANITIZE_REGEX, "_")
                .trim('_')
            return base.ifBlank { "custom_font" }
        }
    }

    @Volatile
    private var customFont: Typeface? = null

    private val customFontsDir: File by lazy {
        File(context.filesDir, CUSTOM_FONTS_DIR).apply { if (!exists()) mkdirs() }
    }

    private val _importedFonts = MutableStateFlow<List<ImportedFontInfo>>(emptyList())
    val importedFonts: StateFlow<List<ImportedFontInfo>> = _importedFonts.asStateFlow()

    private val importedTypefaces = ConcurrentHashMap<String, Typeface>()
    private val styledTypefaceCache = ConcurrentHashMap<TypefaceCacheKey, Typeface>()
    private val refreshLock = Any()

    private val cjkBoldBaseTypeface: Typeface by lazy {
        Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val assetTypefaces: Map<CustomFontFamily, Lazy<Typeface?>> =
        CustomFontFamily.entries.associateWith { family ->
            lazy {
                val path = assetPathFor(family) ?: return@lazy Typeface.SANS_SERIF
                loadAssetTypeface(family.displayName, path)
            }
        }

    private val mangoFallbackBaseTypeface: Typeface? by lazy {
        loadAssetTypeface("YourHighschoolCrush", MANGO_FALLBACK_ASSET_PATH)
    }

    private val styledMangoFallbackTypefaces = mutableMapOf<Int, Typeface>()

    private val assetCoverages = mutableMapOf<String, FontGlyphCoverage>()

    init {
        backgroundScope.launch {
            refreshImportedFontsSync()
        }
    }

    private fun refreshImportedFontsSync(): List<ImportedFontInfo> = synchronized(refreshLock) {
        val dir = customFontsDir
        val files = dir.listFiles { file ->
            file.isFile &&
                !file.name.endsWith(".tmp", ignoreCase = true) &&
                file.extension.lowercase() in SUPPORTED_FONT_EXTENSIONS
        }?.toList().orEmpty()

        val entries = files.mapNotNull { file ->
            val displayName = readDisplayNameFromFile(file) ?: file.nameWithoutExtension
            ImportedFontInfo(
                id = file.name,
                displayName = displayName,
                filePath = file.absolutePath
            )
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })

        _importedFonts.value = entries
        return entries
    }

    private fun readDisplayNameFromFile(file: File): String? {
        return OpenTypeNameReader.readFamilyName(file)
    }

    private fun loadAssetTypeface(displayName: String, path: String): Typeface? {
        return try {
            Typeface.createFromAsset(context.assets, path).also {
                Log.i(TAG, "Loaded $displayName font from assets/$path")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load $displayName font from assets/$path: ${e.message}", e)
            null
        }
    }

    private fun getCoverageForAsset(path: String): FontGlyphCoverage {
        synchronized(assetCoverages) {
            assetCoverages[path]?.let { return it }
            val loaded = try {
                context.assets.open(path).use { OpenTypeCmapReader.readCoverage(it) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read glyph coverage for assets/$path: ${e.message}", e)
                FontGlyphCoverage.EMPTY
            }
            assetCoverages[path] = loaded
            return loaded
        }
    }

    fun getTypefaceForFamily(fontFamily: CustomFontFamily): Typeface? {
        return assetTypefaces[fontFamily]?.value
    }

    fun getTypefaceForImportedFont(fontId: String?): Typeface? {
        val cleanId = fontId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (File(cleanId).name != cleanId) return null
        importedTypefaces[cleanId]?.let { return it }

        val target = File(customFontsDir, cleanId)
        if (!target.isFile) return null
        return runCatching {
            Typeface.createFromFile(target).also { tf ->
                importedTypefaces[cleanId] = tf
            }
        }.getOrNull()
    }

    fun getImportedFontDisplayName(fontId: String?): String? {
        if (fontId.isNullOrBlank()) return null
        return _importedFonts.value.firstOrNull { it.id == fontId }?.displayName
    }

    suspend fun importFonts(uris: List<Uri>): Result<List<ImportedFontInfo>> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No font files selected"))
        }

        val imported = mutableListOf<ImportedFontInfo>()
        var lastFailureReason: String? = null

        for (uri in uris) {
            val rawName = queryDisplayName(uri) ?: "custom_font.ttf"
            val bytes = readBoundedFontBytes(uri)
            if (bytes == null || bytes.isEmpty()) {
                lastFailureReason = "Could not read $rawName (empty or >25 MB)"
                continue
            }
            if (!OpenTypeNameReader.isValidSfntHeader(bytes)) {
                lastFailureReason = "$rawName is not a valid .ttf or .otf font"
                continue
            }

            val ext = rawName.substringAfterLast('.', "").lowercase().let { candidate ->
                if (candidate in SUPPORTED_FONT_EXTENSIONS) candidate else if (bytes.copyOfRange(0, 4).contentEquals("OTTO".toByteArray())) "otf" else "ttf"
            }
            val parsedName = OpenTypeNameReader.readFamilyName(bytes)
            val baseStem = sanitizeFontFileName(rawName.substringBeforeLast('.').ifBlank { parsedName ?: "font" })
            val targetFile = resolveUniqueTargetFile(baseStem, ext)
            val tempFile = File(customFontsDir, "${targetFile.name}.${System.nanoTime()}.tmp")

            try {
                tempFile.writeBytes(bytes)
                val loadedTypeface = Typeface.createFromFile(tempFile)
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                importedTypefaces[targetFile.name] = loadedTypeface
                styledTypefaceCache.clear()
                imported.add(
                    ImportedFontInfo(
                        id = targetFile.name,
                        displayName = parsedName ?: baseStem.replace('_', ' '),
                        filePath = targetFile.absolutePath
                    )
                )
            } catch (e: Exception) {
                runCatching { tempFile.delete() }
                runCatching { targetFile.delete() }
                lastFailureReason = "Failed to load $rawName: ${e.message ?: "invalid font"}"
            }
        }

        refreshImportedFontsSync()

        if (imported.isEmpty()) {
            Result.failure(IllegalArgumentException(lastFailureReason ?: "No valid .ttf/.otf font files found"))
        } else {
            Result.success(imported)
        }
    }

    suspend fun deleteImportedFont(fontId: String): Boolean = withContext(Dispatchers.IO) {
        if (fontId.isBlank() || File(fontId).name != fontId) return@withContext false
        val target = File(customFontsDir, fontId)
        importedTypefaces.remove(fontId)
        styledTypefaceCache.clear()
        val deleted = !target.exists() || target.delete()
        refreshImportedFontsSync()
        deleted
    }

    private fun resolveUniqueTargetFile(baseStem: String, ext: String): File {
        var candidate = File(customFontsDir, "$baseStem.$ext")
        var counter = 2
        while (candidate.exists()) {
            candidate = File(customFontsDir, "${baseStem}_$counter.$ext")
            counter++
        }
        return candidate
    }

    private fun readBoundedFontBytes(uri: Uri): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(16 * 1024)
                val out = ByteArrayOutputStream()
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_FONT_FILE_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    fun getFallbackSpec(
        language: Language,
        fontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
        fontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
        importedFontId: String? = null
    ): TextFontFallback? {
        if (customFont != null || !importedFontId.isNullOrBlank()) return null
        if (language in CJK_LANGUAGES) return null
        if (fontFamily != CustomFontFamily.MANGO) return null

        val fallbackBase = mangoFallbackBaseTypeface ?: return null
        val styleFlag = toTypefaceStyleFlag(fontStyle)
        val styledFallback = synchronized(styledMangoFallbackTypefaces) {
            styledMangoFallbackTypefaces.getOrPut(styleFlag) {
                Typeface.create(fallbackBase, styleFlag)
            }
        }
        val mangoAsset = assetPathFor(CustomFontFamily.MANGO) ?: return null
        return TextFontFallback(
            primaryCoverage = getCoverageForAsset(mangoAsset),
            fallbackTypeface = styledFallback,
            fallbackCoverage = getCoverageForAsset(MANGO_FALLBACK_ASSET_PATH)
        )
    }

    fun setCustomFont(file: File) {
        if (file.exists()) {
            customFont = Typeface.createFromFile(file)
            styledTypefaceCache.clear()
        }
    }

    fun clearCustomFont() {
        customFont = null
        styledTypefaceCache.clear()
    }

    fun getTypefaceForLanguage(
        language: Language,
        fontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
        fontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
        importedFontId: String? = null
    ): Typeface {
        val activeCustom = customFont
        if (activeCustom != null) {
            val key = TypefaceCacheKey(
                hasCustomFont = true,
                importedFontId = null,
                isCjk = false,
                fontFamily = CustomFontFamily.SYSTEM_DEFAULT,
                fontStyle = fontStyle
            )
            return styledTypefaceCache.getOrPut(key) {
                Typeface.create(activeCustom, toTypefaceStyleFlag(fontStyle))
            }
        }

        val imported = getTypefaceForImportedFont(importedFontId)
        val resolvedImportedId = if (imported != null) importedFontId?.trim() else null
        val isCjk = language in CJK_LANGUAGES
        val key = TypefaceCacheKey(
            hasCustomFont = false,
            importedFontId = resolvedImportedId,
            isCjk = if (resolvedImportedId != null) false else isCjk,
            fontFamily = if (resolvedImportedId != null || isCjk) CustomFontFamily.SYSTEM_DEFAULT else fontFamily,
            fontStyle = fontStyle
        )
        return styledTypefaceCache.getOrPut(key) {
            val baseTypeface = imported ?: if (isCjk) {
                cjkBoldBaseTypeface
            } else {
                getTypefaceForFamily(fontFamily) ?: Typeface.SANS_SERIF
            }
            Typeface.create(baseTypeface, toTypefaceStyleFlag(fontStyle))
        }
    }

    private fun toTypefaceStyleFlag(fontStyle: CustomFontStyle): Int = when (fontStyle) {
        CustomFontStyle.NORMAL -> Typeface.NORMAL
        CustomFontStyle.BOLD -> Typeface.BOLD
        CustomFontStyle.ITALIC -> Typeface.ITALIC
        CustomFontStyle.BOLD_ITALIC -> Typeface.BOLD_ITALIC
    }
}
