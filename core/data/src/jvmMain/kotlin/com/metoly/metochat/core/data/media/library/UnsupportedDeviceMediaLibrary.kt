package com.metoly.metochat.core.data.media.library

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.library.DeviceMediaLibrary
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaLibraryAccess
import com.metoly.metochat.core.model.media.MediaLibraryError

/** Desktop operating systems have no shared photo library: photos come from the file picker. */
internal object UnsupportedDeviceMediaLibrary : DeviceMediaLibrary {

    override val isSupported: Boolean = false

    override fun access(): MediaLibraryAccess = MediaLibraryAccess.Denied

    override suspend fun recent(limit: Int): AppResult<List<DeviceMedia>, MediaLibraryError> =
        AppResult.Failure(MediaLibraryError.Unsupported)

    override suspend fun thumbnail(mediaId: String, sizePx: Int): ByteArray? = null

    override suspend fun toLocalFile(media: DeviceMedia): AppResult<LocalFile, MediaLibraryError> =
        AppResult.Failure(MediaLibraryError.Unsupported)
}
