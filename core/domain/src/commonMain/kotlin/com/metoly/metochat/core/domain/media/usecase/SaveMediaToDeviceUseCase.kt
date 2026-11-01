@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.media.library.DeviceMediaSaver
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.domain.message.isVideo
import com.metoly.metochat.core.domain.message.source
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.isVisual

/**
 * Saves a photo or video of a chat to the device's gallery as [fileName], downloading it into the
 * app's media store first when this device does not hold it. Confirmed MLS downloads retain
 * ciphertext for offline cache rehydration; unconfirmed previews remain cache-only. Legacy
 * downloads remain persistent plaintext copies.
 *
 * A save that succeeded is remembered next to the file: the app knows it already put this photo in
 * the gallery, instead of offering the same save as if it were new.
 *
 * Galleries hold pictures only: voice messages and audio files are exported with the system's
 * file saver instead (UI work), and are refused here.
 */
public class SaveMediaToDeviceUseCase(
    private val download: DownloadMediaUseCase,
    private val mediaFiles: MediaFileRepository,
    private val saver: DeviceMediaSaver,
) {
    public suspend operator fun invoke(item: ConversationMediaItem, fileName: String): EmptyResult<MediaSaveError> {
        if (!item.file.isVisual) return AppResult.Failure(MediaSaveError.Unknown)
        val source = item.source
        val kind = if (item.isVideo) MediaFileKind.Video else MediaFileKind.Image
        val uri = when (val local = download(source, fileName, kind)) {
            is AppResult.Success -> local.data
            is AppResult.Failure -> return AppResult.Failure(local.error.toSaveError())
        }
        val saved = saver.save(uri, fileName, isVideo = item.isVideo)
        if (saved is AppResult.Success && source is MediaSource.Remote) mediaFiles.markSavedToDevice(source.path)
        return saved
    }

    private fun MediaError.toSaveError(): MediaSaveError = when (this) {
        MediaError.Network -> MediaSaveError.Network
        MediaError.NotFound -> MediaSaveError.NotFound
        MediaError.SessionExpired, MediaError.Unknown -> MediaSaveError.Unknown
    }
}
