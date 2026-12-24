package com.yuu18id.mangatranslator

import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry
import com.yuu18id.mangatranslator.di.ImageHttpClient
import dagger.hilt.android.HiltAndroidApp
import org.opencv.android.OpenCVLoader
import javax.inject.Inject
import javax.inject.Provider
import okhttp3.OkHttpClient

@HiltAndroidApp
class MangaTranslatorApp : Application(), ImageLoaderFactory {

    @Inject
    @ImageHttpClient
    lateinit var okHttpClientProvider: Provider<OkHttpClient>

    override fun onCreate() {
        super.onCreate()
        initOpenCv()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            ScratchMemoryTrimRegistry.trimAll()
        }
    }

    override fun newImageLoader(): ImageLoader {
        val client = if (::okHttpClientProvider.isInitialized) {
            okHttpClientProvider.get()
        } else {
            OkHttpClient()
        }
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(128L * 1024 * 1024) // 128 MB disk cache
                    .build()
            }
            .crossfade(false)
            .allowHardware(false) // Disable hardware bitmaps to prevent HWUI destroyed mutex crashes in Compose
            .allowRgb565(false)
            .respectCacheHeaders(false)
            .build()
    }

    private fun initOpenCv() {
        val loaded = runCatching { OpenCVLoader.initDebug() }
            .onFailure { Log.e("MangaTranslatorApp", "OpenCVLoader.initDebug() threw", it) }
            .getOrDefault(false)
        if (loaded) {
            Log.d("MangaTranslatorApp", "OpenCV initialized successfully with OpenCVLoader.initDebug()")
            return
        }
        Log.w("MangaTranslatorApp", "OpenCVLoader.initDebug() returned false, trying System.loadLibrary(\"opencv_java4\")...")
        runCatching { System.loadLibrary("opencv_java4") }
            .onFailure { Log.e("MangaTranslatorApp", "System.loadLibrary(\"opencv_java4\") failed", it) }
    }
}
