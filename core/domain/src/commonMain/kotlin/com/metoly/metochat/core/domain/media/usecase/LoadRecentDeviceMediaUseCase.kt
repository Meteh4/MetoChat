package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.map
import com.metoly.metochat.core.domain.media.library.DeviceMediaLibrary
import com.metoly.metochat.core.model.media.MediaLibraryAccess
import com.metoly.metochat.core.model.media.MediaLibraryError
import com.metoly.metochat.core.model.media.RecentDeviceMedia

/**
 * The newest photos and videos of the device for the attachment panel. Fails with
 * [MediaLibraryError.Unsupported] where there is no library, and with
 * [MediaLibraryError.AccessDenied] until the user allows access.
 */
public class LoadRecentDeviceMediaUseCase(private val library: DeviceMediaLibrary) {

    /** `false` where there is no photo library (the panel shows no recent photos). */
    public val isSupported: Boolean get() = library.isSupported

    public suspend operator fun invoke(limit: Int = DEFAULT_LIMIT): AppResult<RecentDeviceMedia, MediaLibraryError> {
        if (!library.isSupported) return AppResult.Failure(MediaLibraryError.Unsupported)
        val access = library.access()
        if (access == MediaLibraryAccess.Denied) return AppResult.Failure(MediaLibraryError.AccessDenied)
        return library.recent(limit).map { items -> RecentDeviceMedia(items, isLimited = access == MediaLibraryAccess.Limited) }
    }

    public companion object {
        /** Enough for a few screens of the panel; older items are one tap away in the system picker. */
        public const val DEFAULT_LIMIT: Int = 60
    }
}
