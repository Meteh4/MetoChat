package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.library.DeviceMediaLibrary
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaLibraryError

/** Turns a photo or video of the device library into a file the composer can attach. */
public class ImportDeviceMediaUseCase(private val library: DeviceMediaLibrary) {

    public suspend operator fun invoke(media: DeviceMedia): AppResult<LocalFile, MediaLibraryError> =
        if (library.isSupported) library.toLocalFile(media) else AppResult.Failure(MediaLibraryError.Unsupported)
}
