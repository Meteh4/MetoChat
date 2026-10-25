@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.blocked

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.usecase.LoadBlockedUsersPageUseCase
import com.metoly.metochat.core.domain.friend.usecase.SetBlockedUserUseCase
import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Profile tab's blocked-accounts sheet (ADR 0029 §3).
 *
 * A management list, not a feed: it is read on demand when the sheet opens, in keyset pages of 50.
 * Lifting a block removes the row at once; the toast carries an Undo that puts the block back,
 * because the decision is reversible but a mis-tap should not cost another search (R-COMP-43).
 * The other person is never notified in either direction.
 */
internal class BlockedUsersViewModel(
    private val loadPage: LoadBlockedUsersPageUseCase,
    private val setBlocked: SetBlockedUserUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(BlockedUsersUiState())
    val state: StateFlow<BlockedUsersUiState> = _state.asStateFlow()

    private val _effects = Channel<BlockedUsersEffect>(Channel.BUFFERED)
    val effects: Flow<BlockedUsersEffect> = _effects.receiveAsFlow()

    /** Domain rows are kept for the keyset cursor; the UI state only holds the display models. */
    private var pages: List<BlockedUser> = emptyList()
    private var hasMore: Boolean = false

    private val loadMore = LoadMoreController<FriendError>(
        scope = viewModelScope,
        load = { appendNextPage() },
        onFailure = { error ->
            _effects.trySend(BlockedUsersEffect.Failed(error))
            Unit
        },
    )
    val loadMoreStatus: StateFlow<LoadMoreStatus> = loadMore.status

    fun onAction(action: BlockedUsersAction) {
        when (action) {
            BlockedUsersAction.Open -> open()
            BlockedUsersAction.RetryClicked -> refresh()
            BlockedUsersAction.LoadMore -> loadMore.loadMore()
            BlockedUsersAction.RetryLoadMore -> loadMore.retry()
            is BlockedUsersAction.UnblockClicked -> askToUnblock(action.user)
            BlockedUsersAction.ConfirmUnblock -> confirmUnblock()
            BlockedUsersAction.DismissConfirmation -> _state.update { it.copy(confirmation = null) }
            is BlockedUsersAction.Undo -> undo(action.user)
        }
    }

    private fun open() {
        if (_state.value.isLoading) return
        loadMore.reset()
        refresh()
    }

    private fun refresh() {
        _state.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            when (val result = loadPage(after = null)) {
                is AppResult.Success -> {
                    pages = result.data
                    hasMore = result.data.size >= LoadBlockedUsersPageUseCase.PAGE_SIZE
                    publish()
                }
                is AppResult.Failure -> _state.update {
                    it.copy(isLoading = false, isLoaded = true, loadError = result.error)
                }
            }
        }
    }

    /** The next keyset page; [LoadMoreController] keeps these one at a time and stops after a failure. */
    private suspend fun appendNextPage(): AppResult<Unit, FriendError> {
        if (!hasMore) return AppResult.Success(Unit)
        return when (val result = loadPage(after = pages.lastOrNull())) {
            is AppResult.Success -> {
                pages = pages + result.data
                hasMore = result.data.size >= LoadBlockedUsersPageUseCase.PAGE_SIZE
                publish()
                AppResult.Success(Unit)
            }
            is AppResult.Failure -> AppResult.Failure(result.error)
        }
    }

    private fun publish() {
        _state.update {
            it.copy(
                users = pages.map { row -> row.toUi() }.toImmutableList(),
                isLoading = false,
                isLoaded = true,
                hasMore = hasMore,
                loadError = null,
            )
        }
    }

    private fun askToUnblock(user: BlockedUserUi) {
        if (_state.value.busyUserId != null) return
        _state.update { it.copy(confirmation = user) }
    }

    private fun confirmUnblock() {
        val user = _state.value.confirmation ?: return
        if (_state.value.busyUserId != null) return
        _state.update { it.copy(confirmation = null, busyUserId = user.userId.value) }
        viewModelScope.launch {
            when (val result = setBlocked(user.userId, blocked = false)) {
                is AppResult.Success -> {
                    pages = pages.filterNot { it.userId == user.userId }
                    _state.update { it.copy(busyUserId = null) }
                    publish()
                    _effects.send(BlockedUsersEffect.Unblocked(user))
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busyUserId = null) }
                    _effects.send(BlockedUsersEffect.Failed(result.error))
                }
            }
        }
    }

    private fun undo(user: BlockedUserUi) {
        if (_state.value.busyUserId != null) return
        _state.update { it.copy(busyUserId = user.userId.value) }
        viewModelScope.launch {
            when (val result = setBlocked(user.userId, blocked = true)) {
                is AppResult.Success -> {
                    _state.update { it.copy(busyUserId = null) }
                    // Re-blocking sets `created_at = now()` on the server, so the account belongs
                    // at the top of a fresh first page — which is what the user expects from Undo.
                    refresh()
                    _effects.send(BlockedUsersEffect.Restored(user))
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busyUserId = null) }
                    _effects.send(BlockedUsersEffect.Failed(result.error))
                }
            }
        }
    }
}
