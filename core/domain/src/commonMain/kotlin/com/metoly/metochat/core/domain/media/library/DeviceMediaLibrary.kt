package com.metoly.metochat.core.domain.media.library

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaLibraryAccess
import com.metoly.metochat.core.model.media.MediaLibraryError

/**
 * The device's photo library, read for the recent photos of the attachment panel. Asking for
 * access is UI work (`core:ui` `AppPermission.PhotoLibrary`); this only reads what was granted.
 */
public interface DeviceMediaLibrary {

    /** `false` where there is no photo library the app can read (desktop): the UI hides it. */
    public val isSupported: Boolean

    /** What the user currently allows (it can change in the system settings at any time). */
    public fun access(): MediaLibraryAccess

    /** The newest photos and videos, newest first, at most [limit]. */
    public suspend fun recent(limit: Int): AppResult<List<DeviceMedia>, MediaLibraryError>

    /**
     * A preview of [mediaId] about [sizePx] pixels on its shorter side, encoded (JPEG); `null`
     * when there is none (e.g. the item was deleted).
     */
    public suspend fun thumbnail(mediaId: String, sizePx: Int): ByteArray?

    /**
     * The file of [media] for sending. Platforms without readable library URIs (iOS) copy it
     * into the app's cache first, downloading it from iCloud when needed.
     */
    public suspend fun toLocalFile(media: DeviceMedia): AppResult<LocalFile, MediaLibraryError>
}
