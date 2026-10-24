@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.RetentionJobRepository
import com.metoly.metochat.core.domain.message.repository.RetentionRunLog
import kotlinx.coroutines.flow.Flow

/**
 * Observes the latest retention run log entries (newest first) for the UI audit trail.
 */
public class ObserveRetentionRunsUseCase(
    private val repository: RetentionJobRepository,
) {

    public operator fun invoke(): Flow<List<RetentionRunLog>> =
        repository.observeRetentionRuns()
}
