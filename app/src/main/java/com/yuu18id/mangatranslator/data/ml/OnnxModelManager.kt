package com.yuu18id.mangatranslator.data.ml

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OnnxModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    val ortEnvironment: OrtEnvironment
) : ComponentCallbacks2 {

    companion object {
        private const val TAG = "MangaTranslator"
        private val LEGACY_OBSOLETE_FILES = listOf(
            "ocr_ctc_48px.onnx",
            "ocr_ctc_48px_int8.onnx",
            "manga_ocr_encoder.onnx",
            "manga_ocr_decoder.onnx",
            "manga_ocr_vocab.txt",
            "ctd_detector.onnx",
            "ctd_detector_int8.onnx"
        )
    }

    enum class ModelType(val filename: String) {
        OGKALU_DETECTOR("ogkalu_detector_v4_s_int8.onnx"),
        COMIC_TEXT_MASK("comic_text_mask.onnx"),
        AOT_INPAINTER("aot_inpainter.onnx"),
        HAYAI_OCR_PREFILL("hayai_prefill_int8.onnx"),
        HAYAI_OCR_DECODER("hayai_decode_int8.onnx")
    }

    /**
     * Tracks active native `OrtSession` borrowers so `release*()`/`onTrimMemory()` can detach
     * a session immediately while deferring native `OrtSession.close()` until active inference returns.
     */
    internal class SessionSlot<T>(
        val value: T,
        private val onClose: (T) -> Unit
    ) {
        private var activeLeases = 0
        private var closeRequested = false

        fun acquire() {
            activeLeases++
        }

        fun release(): Boolean {
            if (activeLeases > 0) {
                activeLeases--
            }
            if (closeRequested && activeLeases == 0) {
                onClose(value)
                return true
            }
            return false
        }

        fun requestClose(): Boolean {
            closeRequested = true
            if (activeLeases == 0) {
                onClose(value)
                return true
            }
            return false
        }
    }

    class SessionLease internal constructor(
        private val lock: Any,
        private val slot: SessionSlot<OrtSession>
    ) : Closeable {
        val session: OrtSession get() = slot.value
        private val released = AtomicBoolean(false)

        override fun close() {
            if (!released.compareAndSet(false, true)) return
            synchronized(lock) {
                slot.release()
            }
        }
    }

    private val modelDir = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }
    private val sessionCache = ConcurrentHashMap<ModelType, SessionSlot<OrtSession>>()
    private val sessionCreationLocks = ConcurrentHashMap<ModelType, Any>()
    private val closeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "OrtSessionCloser").apply { isDaemon = true }
    }
    private val modelFileCache = ConcurrentHashMap<ModelType, File>()
    private val modelFileLock = Any()
    @Volatile
    private var legacyCleanupDone = false

    init {
        context.registerComponentCallbacks(this)
    }

    /**
     * Checks whether the model exists in internal storage, bundled APK assets, or sideloaded
     * external storage WITHOUT triggering 100+ MB file extraction.
     */
    fun isModelAvailable(type: ModelType): Boolean {
        modelFileCache[type]?.takeIf { it.exists() && it.length() > 0 }?.let { return true }
        val internalFile = File(modelDir, type.filename)
        if (internalFile.exists() && internalFile.length() > 0) return true
        val inAssets = runCatching {
            context.assets.openFd("models/${type.filename}").use { it.length > 0 }
        }.getOrElse {
            runCatching {
                context.assets.list("models")?.contains(type.filename) == true
            }.getOrDefault(false)
        }
        if (inAssets) return true
        val extFile = context.getExternalFilesDir("models")?.let { File(it, type.filename) }
        return extFile != null && extFile.exists() && extFile.length() > 1024
    }

    fun getModelFile(type: ModelType): File? {
        modelFileCache[type]?.takeIf { it.exists() && it.length() > 0 }?.let { return it }

        return synchronized(modelFileLock) {
            modelFileCache[type]?.takeIf { it.exists() && it.length() > 0 }?.let { return@synchronized it }
            resolveModelFileLocked(type)?.also { resolved ->
                if (resolved.exists() && resolved.length() > 0) {
                    modelFileCache[type] = resolved
                }
            }
        }
    }

    private fun resolveModelFileLocked(type: ModelType): File? {
        cleanupLegacyModelFilesOnce()
        val file = File(modelDir, type.filename)

        // 1. Check if bundled in app assets and extract if missing or size mismatch
        try {
            val assetSize = runCatching {
                context.assets.openFd("models/${type.filename}").use { it.length }
            }.getOrDefault(-1L)

            if (file.exists() && file.length() > 0) {
                if (assetSize > 0 && file.length() == assetSize) {
                    return file
                } else if (assetSize <= 0) {
                    return file
                }
            }

            // Extract from assets to internal private storage atomically
            val assetStream = runCatching { context.assets.open("models/${type.filename}") }.getOrNull()
            if (assetStream != null) {
                android.util.Log.i(TAG, "Extracting asset model 'models/${type.filename}' to ${file.absolutePath}...")
                val tempFile = File(modelDir, "${type.filename}.tmp")
                try {
                    assetStream.use { inputStream ->
                        tempFile.outputStream().use { outputStream ->
                            inputStream.copyTo(outputStream, bufferSize = 256 * 1024)
                        }
                    }
                    if (tempFile.exists() && tempFile.length() > 0 && replaceFileSafely(tempFile, file)) {
                        android.util.Log.i(TAG, "Successfully extracted ${type.filename} (${file.length()} bytes)")
                        return file
                    }
                } finally {
                    if (tempFile.exists()) tempFile.delete()
                }
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Could not extract asset model ${type.filename}: ${e.message}")
            if (file.exists() && file.length() > 0) return file
        }

        if (file.exists() && file.length() > 0) {
            return file
        }

        // 2. Check external directory for optional/sideloaded models (e.g. INT8 quantized models not bundled in assets)
        val extDir = context.getExternalFilesDir("models")
        val extFile = if (extDir != null) File(extDir, type.filename) else null
        if (extFile != null && extFile.exists() && extFile.length() > 1024) {
            // Safely copy sideloaded external model into private app storage via temp file
            val tempFile = File(modelDir, "${type.filename}.tmp")
            try {
                if (!file.exists() || file.length() != extFile.length()) {
                    android.util.Log.i(TAG, "Copying external model ${extFile.name} to internal secure storage...")
                    extFile.inputStream().use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 256 * 1024)
                        }
                    }
                    if (tempFile.length() == extFile.length()) {
                        replaceFileSafely(tempFile, file)
                    }
                }
                if (file.exists() && file.length() == extFile.length()) return file
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Failed copying external model to internal storage, falling back to extFile: ${e.message}")
                return extFile
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }

        return null
    }

    private fun replaceFileSafely(sourceTemp: File, target: File): Boolean {
        if (sourceTemp.renameTo(target)) return true
        val backup = File(target.parentFile, "${target.name}.bak")
        if (backup.exists()) backup.delete()
        val hadTarget = target.exists()
        if (hadTarget && !target.renameTo(backup)) {
            return false
        }
        return if (sourceTemp.renameTo(target)) {
            if (backup.exists()) backup.delete()
            true
        } else {
            if (hadTarget && backup.exists()) {
                backup.renameTo(target)
            }
            false
        }
    }

    fun acquireSession(type: ModelType, useNnapi: Boolean = false): SessionLease {
        // Fast path: O(1) cache lookup under sessionCache lock only.
        synchronized(sessionCache) {
            sessionCache[type]?.let { existing ->
                existing.acquire()
                return SessionLease(sessionCache, existing)
            }
        }

        // Slow path: perform disk extraction and native OrtSession compilation OUTSIDE
        // synchronized(sessionCache) so Main Thread release*/onTrimMemory/onTimeout calls never ANR.
        val creationLock = sessionCreationLocks.computeIfAbsent(type) { Any() }
        synchronized(creationLock) {
            synchronized(sessionCache) {
                sessionCache[type]?.let { existing ->
                    existing.acquire()
                    return SessionLease(sessionCache, existing)
                }
            }

            val file = getModelFile(type)
                ?: throw IllegalStateException("Model ${type.filename} not available in assets or storage")

            android.util.Log.i(TAG, "Creating ONNX Session for ${type.name} (file=${file.name}, size=${file.length() / (1024 * 1024)}MB, useNnapi=$useNnapi)")
            val session = configureSessionOptions(type, useNnapi).use { options ->
                ortEnvironment.createSession(file.absolutePath, options)
            }
            val newSlot = SessionSlot(session) { s ->
                closeExecutor.execute { runCatching { s.close() } }
            }

            synchronized(sessionCache) {
                val existing = sessionCache[type]
                if (existing != null) {
                    closeExecutor.execute { runCatching { session.close() } }
                    existing.acquire()
                    return SessionLease(sessionCache, existing)
                }
                sessionCache[type] = newSlot
                newSlot.acquire()
                return SessionLease(sessionCache, newSlot)
            }
        }
    }

    fun releaseHeavySessions() {
        synchronized(sessionCache) {
            val hayaiPrefill = sessionCache.remove(ModelType.HAYAI_OCR_PREFILL)
            val hayaiDecoder = sessionCache.remove(ModelType.HAYAI_OCR_DECODER)
            val closedPrefill = hayaiPrefill?.requestClose() ?: false
            val closedDecoder = hayaiDecoder?.requestClose() ?: false
            if (hayaiPrefill != null || hayaiDecoder != null) {
                android.util.Log.i(
                    TAG,
                    "Detached heavy Hayai OCR ONNX sessions (closedNow=${closedPrefill || closedDecoder})"
                )
            }
        }
    }

    fun releaseAllSessions() {
        synchronized(sessionCache) {
            val entries = sessionCache.values.toList()
            sessionCache.clear()
            entries.forEach { it.requestClose() }
        }
    }

    private fun configureSessionOptions(type: ModelType, useNnapi: Boolean): OrtSession.SessionOptions {
        val options = OrtSession.SessionOptions()
        val availableCores = Runtime.getRuntime().availableProcessors()
        val numThreads = availableCores.coerceIn(2, 4)
        options.setIntraOpNumThreads(numThreads)
        options.setInterOpNumThreads(1)
        if (type == ModelType.HAYAI_OCR_DECODER) {
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            options.setMemoryPatternOptimization(false)
        } else {
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        if (useNnapi) {
            try {
                options.addNnapi()
            } catch (e: Exception) {
                android.util.Log.w(TAG, "NNAPI unavailable for ${type.name}, falling back to CPU: ${e.message}")
            }
        }
        return options
    }

    private fun cleanupLegacyModelFilesOnce() {
        if (legacyCleanupDone) return
        legacyCleanupDone = true
        for (name in LEGACY_OBSOLETE_FILES) {
            runCatching {
                val f = File(modelDir, name)
                if (f.exists() && f.delete()) {
                    android.util.Log.i(TAG, "Removed obsolete legacy model file: $name")
                }
                val tmp = File(modelDir, "$name.tmp")
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                releaseAllSessions()
            }
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                releaseHeavySessions()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {}

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        releaseAllSessions()
    }
}
