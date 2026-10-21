@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.domain.user.repository.DataExportRepository
import com.metoly.metochat.core.model.user.DataExportJob
import kotlinx.coroutines.flow.StateFlow

/**
 * Observes the signed-in user's most recent DSAR personal data export job (ADR 0037).
 */
public class ObserveLatestDataExportJobUseCase(
    private val dataExportRepository: DataExportRepository,
) {
    public operator fun invoke(): StateFlow<DataExportJob?> = dataExportRepository.latestJob
}
