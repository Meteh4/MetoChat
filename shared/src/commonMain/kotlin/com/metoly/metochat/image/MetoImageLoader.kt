package com.metoly.metochat.image

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import okio.Path

private const val MEMORY_CACHE_PERCENT = 0.25
private const val DISK_CACHE_MAX_BYTES = 100L * 1024 * 1024

/** The app's single Coil [ImageLoader] (R-IMG-2), installed by `App` with `setSingletonImageLoaderFactory`. */
internal fun createMetoImageLoader(context: PlatformContext): ImageLoader =
    ImageLoader.Builder(context)
        .components { add(KtorNetworkFetcherFactory()) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, MEMORY_CACHE_PERCENT).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(imageDiskCacheDirectory(context))
                .maxSizeBytes(DISK_CACHE_MAX_BYTES)
                .build()
        }
        .build()

internal const val IMAGE_CACHE_DIRECTORY_NAME: String = "image_cache"

/** Platform cache directory for downloaded images (the OS may clear it when storage runs low). */
internal expect fun imageDiskCacheDirectory(context: PlatformContext): Path
