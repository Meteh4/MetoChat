@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.usecase.ObserveRetentionRunsUseCase
import com.metoly.metochat.core.domain.message.usecase.RunRetentionJobUseCase
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

public class RetentionViewModel(
    private val runRetentionJob: RunRetentionJobUseCase,
    private val observeRetentionRuns: ObserveRetentionRunsUseCase,
) : ViewModel() {

    private val _effects = Channel<RetentionEffect>(Channel.BUFFERED)
    public val effects: Flow<RetentionEffect> = _effects.receiveAsFlow()

    private val _uiState = MutableStateFlow(RetentionUiState())
    public val uiState: StateFlow<RetentionUiState> = _uiState

    public fun onAction(action: RetentionAction) {
        when (action) {
            RetentionAction.Refresh -> refresh()
            RetentionAction.RunCleanupClicked -> openConfirm()
            RetentionAction.ConfirmRun -> runCleanup()
            RetentionAction.CancelConfirm -> closeConfirm()
            RetentionAction.DismissError -> dismissError()
        }
    }

    private fun refresh() {
        _uiState.value = _uiState.value.copy(isLoading = true, error = null)
        viewModelScope.launch {
            val runs = observeRetentionRuns().first()
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                runs = runs.toImmutableList(),
            )
        }
    }

    private fun openConfirm() {
        _uiState.value = _uiState.value.copy(isConfirmDialogOpen = true)
    }

    private fun closeConfirm() {
        _uiState.value = _uiState.value.copy(isConfirmDialogOpen = false)
    }

    private fun dismissError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    private fun runCleanup() {
        closeConfirm()
        _uiState.value = _uiState.value.copy(isRunning = true, error = null)
        viewModelScope.launch {
            val result = runRetentionJob()
            when (result) {
                is AppResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        result = result,
                        error = null,
                    )
                    _effects.trySend(RetentionEffect.ShowCleanupSuccess)
                }
                is AppResult.Failure -> {
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        error = result.error,
                    )
                    _effects.trySend(RetentionEffect.ShowError(result.error))
                }
            }
        }
    }

    // Initial load: populate runs on first observation.
    init {
        viewModelScope.launch {
            val runs = observeRetentionRuns().first()
            _uiState.value = _uiState.value.copy(runs = runs.toImmutableList())
        }
    }
}
