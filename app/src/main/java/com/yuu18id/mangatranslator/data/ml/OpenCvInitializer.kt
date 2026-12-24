package com.yuu18id.mangatranslator.data.ml

import android.util.Log
import org.opencv.android.OpenCVLoader

/**
 * Thread-safe lazy OpenCV native library loader.
 *
 * Defers loading `libopencv_java4.so` off `Application.onCreate()` so cold-start time and
 * memory footprint stay minimal when users only browse history, gallery, or settings.
 */
object OpenCvInitializer {
    private const val TAG = "OpenCvInitializer"

    @Volatile
    private var loaded: Boolean = false

    private val lock = Any()

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(lock) {
            if (loaded) return true
            val ok = runCatching { OpenCVLoader.initDebug() }
                .onFailure { Log.e(TAG, "OpenCVLoader.initDebug() threw", it) }
                .getOrDefault(false)
            if (ok) {
                loaded = true
                Log.d(TAG, "OpenCV initialized lazily with OpenCVLoader.initDebug()")
                return true
            }
            Log.w(TAG, "OpenCVLoader.initDebug() returned false, trying System.loadLibrary(\"opencv_java4\")...")
            val fallbackOk = runCatching {
                System.loadLibrary("opencv_java4")
                true
            }.onFailure {
                Log.e(TAG, "System.loadLibrary(\"opencv_java4\") failed", it)
            }.getOrDefault(false)
            if (fallbackOk) {
                loaded = true
            }
            return fallbackOk
        }
    }
}
