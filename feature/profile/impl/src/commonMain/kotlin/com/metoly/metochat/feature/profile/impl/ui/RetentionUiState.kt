@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.RetentionJobResult
import com.metoly.metochat.core.domain.message.repository.RetentionRunLog
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Instant

/** UI state for the data retention screen. */
public data class RetentionUiState(
    public val isLoading: Boolean = false,
    public val result: AppResult<RetentionJobResult, String>? = null,
    public val runs: ImmutableList<RetentionRunLog> = emptyList<RetentionRunLog>().toImmutableList(),
    public val error: String? = null,
    public val isConfirmDialogOpen: Boolean = false,
    public val isRunning: Boolean = false,
) {

    public val latestRun: RetentionRunLog?
        get() = runs.firstOrNull()

    public val hasRuns: Boolean
        get() = runs.isNotEmpty()
}

/** User intents on the retention screen. */
public sealed interface RetentionAction {
    public object Refresh : RetentionAction
    public object RunCleanupClicked : RetentionAction
    public object ConfirmRun : RetentionAction
    public object CancelConfirm : RetentionAction
    public object DismissError : RetentionAction
}

/** One-off events emitted by the retention ViewModel. */
public sealed interface RetentionEffect {
    public object ShowCleanupSuccess : RetentionEffect
    public data class ShowError(val message: String) : RetentionEffect
    public data class ShowRunning(val isRunning: Boolean) : RetentionEffect
}
