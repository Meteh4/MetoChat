@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.blocked

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.core.ui.user.UserTilePlaceholder
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_action_unblock
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_action_unblock_cd
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_empty_body
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_empty_title
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_error_body
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_retry
import org.jetbrains.compose.resources.stringResource

private const val PLACEHOLDER_COUNT = 3
private const val KEY_EMPTY = "blocked_empty"
private const val KEY_FOOTER = "blocked_footer"
private const val CONTENT_TYPE_ROW = "blocked_row"
private const val CONTENT_TYPE_PLACEHOLDER = "blocked_placeholder"
private const val CONTENT_TYPE_STATE = "blocked_state"
private val ProgressSize = 20.dp

@Composable
internal fun BlockedUsersList(
    state: BlockedUsersUiState,
    loadMoreStatus: LoadMoreStatus,
    onAction: (BlockedUsersAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val loadError = state.loadError
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = state.hasMore && state.isLoaded && loadError == null,
        status = loadMoreStatus,
        onLoadMore = { onAction(BlockedUsersAction.LoadMore) },
    )
    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(bottom = MetoSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        when {
            !state.isLoaded -> items(
                count = PLACEHOLDER_COUNT,
                key = { index -> "blocked_placeholder_$index" },
                contentType = { CONTENT_TYPE_PLACEHOLDER },
            ) {
                UserTilePlaceholder()
            }

            loadError != null && state.users.isEmpty() -> item(
                key = KEY_EMPTY,
                contentType = CONTENT_TYPE_STATE,
            ) {
                BlockedUsersError(error = loadError, onRetry = { onAction(BlockedUsersAction.RetryClicked) })
            }

            state.users.isEmpty() -> item(key = KEY_EMPTY, contentType = CONTENT_TYPE_STATE) {
                BlockedUsersEmpty()
            }

            else -> {
                items(
                    items = state.users,
                    key = { it.userId.value },
                    contentType = { CONTENT_TYPE_ROW },
                ) { user ->
                    BlockedUserRow(
                        user = user,
                        isBusy = state.busyUserId == user.userId.value,
                        enabled = state.busyUserId == null,
                        onAction = onAction,
                    )
                }
                if (loadMoreStatus != LoadMoreStatus.Idle) {
                    item(key = KEY_FOOTER, contentType = CONTENT_TYPE_STATE) {
                        LoadMoreFooter(
                            status = loadMoreStatus,
                            onRetry = { onAction(BlockedUsersAction.RetryLoadMore) },
                        )
                    }
                }
            }
        }
    }
}

/** A failed first read keeps its own face: the mapped reason and the way to ask again. */
@Composable
private fun BlockedUsersError(error: FriendError, onRetry: () -> Unit) {
    MetoEmptyState(
        icon = MetoIcons.Block,
        title = stringResource(Res.string.profile_blocked_error_body),
        body = stringResource(error.message()),
        tint = MetoSettingColors.Privacy,
        modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xl),
        action = {
            TextButton(onClick = onRetry) {
                Text(stringResource(Res.string.profile_blocked_retry))
            }
        },
    )
}

@Composable
private fun BlockedUsersEmpty() {
    MetoEmptyState(
        icon = MetoIcons.Block,
        title = stringResource(Res.string.profile_blocked_empty_title),
        body = stringResource(Res.string.profile_blocked_empty_body),
        tint = MetoSettingColors.Privacy,
        modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xl),
    )
}

/** One blocked account as the app's people tile, with the action that lets them back in. */
@Composable
private fun BlockedUserRow(
    user: BlockedUserUi,
    isBusy: Boolean,
    enabled: Boolean,
    onAction: (BlockedUsersAction) -> Unit,
) {
    UserTile(
        title = user.name,
        avatarUrl = user.avatarUrl,
        supportingText = user.handle.takeIf { user.name != user.handle },
        enabled = enabled,
        trailing = {
            Box(
                modifier = Modifier.size(MetoSpacing.touchTarget),
                contentAlignment = Alignment.Center,
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(ProgressSize),
                        strokeWidth = MetoSpacing.xxs,
                    )
                } else {
                    val description = stringResource(Res.string.profile_blocked_action_unblock_cd, user.name)
                    TextButton(
                        onClick = { onAction(BlockedUsersAction.UnblockClicked(user)) },
                        enabled = enabled,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                        contentPadding = PaddingValues(horizontal = MetoSpacing.sm),
                        modifier = Modifier
                            .size(width = 88.dp, height = MetoSpacing.touchTarget)
                            .semantics { contentDescription = description },
                    ) {
                        Text(
                            text = stringResource(Res.string.profile_blocked_action_unblock),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }
                }
            }
        },
    )
}
