@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import okio.Path

private const val DISK_CACHE_MAX_BYTES = 100L * 1024 * 1024

/**
 * The app's single Coil [ImageLoader] (R-IMG-2), installed by `App` with `setSingletonImageLoaderFactory`.
 * Message photos are loaded as [com.metoly.metochat.core.model.media.MediaSource] (see [StoredMediaInterceptor]).
 */
internal fun createMetoImageLoader(context: PlatformContext, mediaRepository: MediaRepository): ImageLoader =
    ImageLoader.Builder(context)
        .components {
            add(StoredMediaInterceptor(mediaRepository))
            add(KtorNetworkFetcherFactory())
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, imageMemoryCachePercent).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(imageDiskCacheDirectory(context))
                .maxSizeBytes(DISK_CACHE_MAX_BYTES)
                .build()
        }
        .build()

internal const val IMAGE_CACHE_DIRECTORY_NAME: String = "image_cache"

/** Platform cache directory for downloaded images (the OS may clear it when storage runs low). */
@Suppress("unused") // Used by the Android actual implementation.
internal expect fun imageDiskCacheDirectory(context: PlatformContext): Path

/**
 * The share of the memory the loader may keep decoded bitmaps in. Coil measures "the memory" as
 * the process heap on Android and the desktop; on iOS the same call reads the **device's** physical
 * memory, where a quarter would be gigabytes — a budget the system kills the app for crossing, and
 * with photo pages decoded at up to 2048 px that is a handful of photos ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md)).
 */
internal expect val imageMemoryCachePercent: Double
