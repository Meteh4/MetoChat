@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath

/**
 * A file a media player can open for a video, a voice message or an audio file: the copy this
 * device already holds, or a streaming URL of the stored file when it holds none.
 *
 * Preferring the copy is what makes playback work offline and stops a replay from costing data and
 * a signed URL every time; the URL is the fallback that keeps media playing when the user never
 * downloaded it.
 */
public class GetPlayableUrlUseCase(
    private val repository: MediaRepository,
    private val mediaFiles: MediaFileRepository,
) {
    public suspend operator fun invoke(source: MediaSource): AppResult<String, MediaError> = when (source) {
        is MediaSource.Local -> AppResult.Success(source.uri)
        is MediaSource.Remote -> {
            val mls = source.path.startsWith(MlsMediaPath.PREFIX)
            if (mls && (source.key == null || source.sizeBytes == null)) {
                AppResult.Failure(MediaError.Unknown)
            } else {
                // A path alone cannot authenticate an MLS cache copy: its key and declared length
                // must bind the cache lookup performed by decryptedCopy().
                val localCopy = if (mls) null else mediaFiles.localFileFor(source.path)
                when {
                    localCopy != null -> AppResult.Success(localCopy)
                    // A sealed object has no playable URL: the player has to be handed the plain
                    // file, which means downloading and opening it here (ADR 0048 §2.6).
                    source.isSealed -> when (val copy = repository.decryptedCopy(source)) {
                        is AppResult.Success -> copy.data?.let { AppResult.Success(it) }
                            ?: AppResult.Failure(MediaError.Unknown)
                        is AppResult.Failure -> AppResult.Failure(copy.error)
                    }
                    else -> repository.playbackUrl(source.path)
                }
            }
        }
    }
}
