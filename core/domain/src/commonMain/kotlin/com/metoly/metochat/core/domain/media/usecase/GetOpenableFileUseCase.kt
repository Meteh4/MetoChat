@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource

/**
 * A local file for a document, downloading it into the app's media store first when this device
 * does not hold it, so another app can open it — and so it opens again offline and is accounted
 * for in the storage list like every other downloaded file.
 */
public class GetOpenableFileUseCase(private val download: DownloadMediaUseCase) {
    public suspend operator fun invoke(source: MediaSource, fileName: String): AppResult<String, MediaError> =
        download(source = source, fileName = fileName, kind = MediaFileKind.Document)
}
