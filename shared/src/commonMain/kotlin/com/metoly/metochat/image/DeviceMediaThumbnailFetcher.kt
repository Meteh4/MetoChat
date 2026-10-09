package com.metoly.metochat.image

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.pxOrElse
import com.metoly.metochat.core.domain.media.library.DeviceMediaLibrary
import com.metoly.metochat.core.model.media.DeviceMediaThumbnail
import okio.Buffer

/**
 * Loads [DeviceMediaThumbnail]s (recent photos of the attachment panel) from the device library
 * at the size Coil resolved for the view, so a grid cell never decodes a full-size photo
 * (R-IMG-4). Thumbnails are kept in the memory cache only: they are local, never downloaded.
 */
internal class DeviceMediaThumbnailFetcher(
    private val data: DeviceMediaThumbnail,
    private val options: Options,
    private val library: DeviceMediaLibrary,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val sizePx = maxOf(
            options.size.width.pxOrElse { DEFAULT_SIZE_PX },
            options.size.height.pxOrElse { DEFAULT_SIZE_PX },
        )
        val bytes = library.thumbnail(data.mediaId, sizePx) ?: error("No thumbnail for this library item")
        return SourceFetchResult(
            source = ImageSource(source = Buffer().write(bytes), fileSystem = options.fileSystem),
            mimeType = JPEG,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val library: DeviceMediaLibrary) : Fetcher.Factory<DeviceMediaThumbnail> {
        override fun create(data: DeviceMediaThumbnail, options: Options, imageLoader: ImageLoader): Fetcher =
            DeviceMediaThumbnailFetcher(data, options, library)
    }

    /** Memory cache key (Coil adds the size); custom data types are not cached without one. */
    class CacheKeyer : Keyer<DeviceMediaThumbnail> {
        override fun key(data: DeviceMediaThumbnail, options: Options): String = KEY_PREFIX + data.mediaId
    }

    private companion object {
        const val DEFAULT_SIZE_PX = 256
        const val JPEG = "image/jpeg"
        const val KEY_PREFIX = "device-media:"
    }
}
