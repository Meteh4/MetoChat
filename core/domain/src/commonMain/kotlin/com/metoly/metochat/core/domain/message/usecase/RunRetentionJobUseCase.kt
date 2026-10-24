@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.RetentionJobRepository
import com.metoly.metochat.core.domain.message.repository.RetentionJobResult

/**
 * Runs the message / tombstone retention job on the server.
 *
 * The job hard-deletes tombstone rows older than the configured TTL,
 * hard-deletes `message_hidden` markers older than their TTL, and sweeps
 * Storage orphan objects in the `chat-media` bucket.
 */
public class RunRetentionJobUseCase(
    private val repository: RetentionJobRepository,
) {

    public suspend operator fun invoke(): AppResult<RetentionJobResult, String> =
        repository.runRetentionJob()
}
