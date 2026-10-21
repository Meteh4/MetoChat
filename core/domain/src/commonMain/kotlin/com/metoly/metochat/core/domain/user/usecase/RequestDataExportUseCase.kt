@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.user.repository.DataExportRepository
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob

/**
 * Enqueues an asynchronous DSAR personal data export job for the signed-in user (ADR 0037).
 */
public class RequestDataExportUseCase(
    private val dataExportRepository: DataExportRepository,
) {
    public suspend operator fun invoke(
        deliveryMethod: DataExportDeliveryMethod,
    ): AppResult<DataExportJob, DataExportError> =
        dataExportRepository.requestExport(deliveryMethod)
}
