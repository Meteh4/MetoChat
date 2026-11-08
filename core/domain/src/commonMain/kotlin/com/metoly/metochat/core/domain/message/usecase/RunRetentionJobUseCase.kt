@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.RetentionJobRepository
import com.metoly.metochat.core.domain.message.repository.RetentionJobResult

/**
 * Runs the message / tombstone retention job on the server.
 *
 * P00 containment: manual execution is fail-closed while the Storage orphan reference model is
 * unsafe. The backend containment migration (`20270118120300_retention_storage_safety_guard.sql`)
 * removes the direct Storage SQL sweep, and this client gate prevents a UI/admin path from calling
 * `retention_run` even if a future grant accidentally exposes the RPC again.
 *
 * P06 may remove this gate only after the registry-backed Storage API lifecycle, partial-failure
 * handling, and owner manual acceptance are complete. Tombstone TTL cleanup and hidden-marker
 * preservation remain backend responsibilities; this use case does not perform local deletion.
 */
public class RunRetentionJobUseCase(
    private val repository: RetentionJobRepository,
) {

    public suspend operator fun invoke(): AppResult<RetentionJobResult, String> {
        if (RetentionStorageContainment.isClosed) {
            return AppResult.Failure(CONTAINMENT_ERROR_CODE)
        }
        return repository.runRetentionJob()
    }

    public companion object {
        /** Stable client-side containment result; no server call is made while closed. */
        public const val CONTAINMENT_ERROR_CODE: String = "retention_containment_active"
    }
}

/**
 * Closed until P06 replaces the legacy Storage orphan sweep with a verified registry + Storage API
 * worker. This is intentionally not read from user preferences: a per-account setting must not be
 * able to reopen a server-wide destructive maintenance path.
 */
internal object RetentionStorageContainment {
    internal val isClosed: Boolean = true
}
