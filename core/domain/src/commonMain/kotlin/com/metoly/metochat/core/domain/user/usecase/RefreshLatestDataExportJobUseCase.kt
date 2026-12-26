@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.user.repository.DataExportRepository
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob

/**
 * Refreshes the signed-in user's latest DSAR personal data export job from the server (ADR 0037).
 */
public class RefreshLatestDataExportJobUseCase(
    private val dataExportRepository: DataExportRepository,
) {
    public suspend operator fun invoke(): AppResult<DataExportJob?, DataExportError> =
        dataExportRepository.refreshLatestJob()
}
