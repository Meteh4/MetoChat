@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.user.repository.DataExportRepository
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob

/**
 * Downloads the `.zip` archive of a ready DSAR personal data export job to local cache storage so
 * the user can save it to their device (ADR 0037).
 */
public class DownloadDataExportArchiveUseCase(
    private val dataExportRepository: DataExportRepository,
) {
    public suspend operator fun invoke(
        job: DataExportJob,
        onProgress: (Float?) -> Unit = {},
    ): AppResult<String, DataExportError> =
        dataExportRepository.downloadExportArchive(job = job, onProgress = onProgress)
}
