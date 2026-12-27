package com.example

import android.app.ActivityManager
import android.app.Application
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File

class ShinigamiApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(): ImageLoader {
        val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true
        val memPercent = if (isLowRam) 0.18 else 0.26
        val decodeParallelism = if (isLowRam) 3 else 6
        return ImageLoader.Builder(this)
            .okHttpClient { container.coilOkHttpClient }
            .memoryCache {
                MemoryCache.Builder(this)
                    // Adaptive RAM cache with RGB_565 keeps thumbnails & nearby strips hot without OOM
                    .maxSizePercent(memPercent)
                    .strongReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(if (isLowRam) 80L * 1024L * 1024L else 120L * 1024L * 1024L)
                    .build()
            }
            .bitmapFactoryMaxParallelism(decodeParallelism)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(false) // Zero animation lag when scrolling long webtoons & catalog grids
            .respectCacheHeaders(false)
            .build()
    }
}
