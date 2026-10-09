package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.media.library.DeviceMediaSaver
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.message.isVideo
import com.metoly.metochat.core.domain.message.source
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.isVisual

/**
 * Saves a photo or video of a chat to the device's gallery as [fileName], downloading it first
 * when it is only on the server (the download is cached, so sharing it later is instant).
 *
 * Galleries hold pictures only: voice messages and audio files are exported with the system's
 * file saver instead (UI work), and are refused here.
 */
public class SaveMediaToDeviceUseCase(
    private val repository: MediaRepository,
    private val saver: DeviceMediaSaver,
) {
    public suspend operator fun invoke(item: ConversationMediaItem, fileName: String): EmptyResult<MediaSaveError> {
        if (!item.file.isVisual) return AppResult.Failure(MediaSaveError.Unknown)
        val uri = when (val source = item.source) {
            is MediaSource.Local -> source.uri
            is MediaSource.Remote -> when (val download = repository.downloadToCache(source.path, fileName)) {
                is AppResult.Success -> download.data
                is AppResult.Failure -> return AppResult.Failure(download.error.toSaveError())
            }
        }
        return saver.save(uri, fileName, isVideo = item.isVideo)
    }

    private fun MediaError.toSaveError(): MediaSaveError = when (this) {
        MediaError.Network -> MediaSaveError.Network
        MediaError.NotFound -> MediaSaveError.NotFound
        MediaError.SessionExpired, MediaError.Unknown -> MediaSaveError.Unknown
    }
}
