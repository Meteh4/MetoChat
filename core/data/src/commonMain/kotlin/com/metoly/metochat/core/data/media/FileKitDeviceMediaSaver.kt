@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.media.library.DeviceMediaSaver
import com.metoly.metochat.core.model.media.MediaSaveError
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.saveImageToGallery
import io.github.vinceglb.filekit.saveVideoToGallery

/**
 * Saves through FileKit: MediaStore on Android (Pictures / Movies; Android 9 and older need the
 * storage permission, asked by the UI first), PHPhotoLibrary on iOS (add-only access, prompted by
 * the system), the user's Pictures / Videos folder on desktop.
 */
internal class FileKitDeviceMediaSaver : DeviceMediaSaver {

    private val log = Logger.withTag("DeviceMediaSaver")

    override suspend fun save(uri: String, fileName: String, isVideo: Boolean): EmptyResult<MediaSaveError> {
        val file = PlatformFile(uri)
        val result = if (isVideo) {
            FileKit.saveVideoToGallery(file = file, filename = fileName)
        } else {
            FileKit.saveImageToGallery(file = file, filename = fileName)
        }
        return result.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Saving $fileName to the gallery failed" }
                AppResult.Failure(MediaSaveError.Unknown)
            },
        )
    }
}
