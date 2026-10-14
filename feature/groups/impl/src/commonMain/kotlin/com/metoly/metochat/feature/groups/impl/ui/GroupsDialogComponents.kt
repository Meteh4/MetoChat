package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_choose_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_create_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_create_title
import com.metoly.metochat.feature.groups.impl.resources.groups_friends_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name_hint
import com.metoly.metochat.feature.groups.impl.resources.groups_search_no_results
import org.jetbrains.compose.resources.stringResource

private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more_friends"


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreateGroupSheet(dialog: GroupDialogUi.Create, onAction: (GroupsAction) -> Unit) {
    val isCreatingState = rememberUpdatedState(dialog.isCreating)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isCreatingState.value || target != SheetValue.Hidden },
    )
    val searchState = rememberTextFieldState()
    FriendQueryEffect(state = searchState, onAction = onAction)
    val canCreate = dialog.title.isNotBlank() && dialog.selectedFriendIds.isNotEmpty() && !dialog.isCreating

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isCreatingState.value) onAction(GroupsAction.DismissDialog) },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .fillMaxHeight(SHEET_CONTENT_HEIGHT)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            GroupSheetHeader(
                title = stringResource(Res.string.groups_create_title),
                subtitle = stringResource(Res.string.groups_create_subtitle),
            )
            GroupNameField(
                value = dialog.title,
                enabled = !dialog.isCreating,
                onValueChange = { onAction(GroupsAction.CreateTitleChanged(it)) },
            )
            FriendPickerHeader(
                title = stringResource(Res.string.groups_choose_friends),
                selectedCount = dialog.selectedFriendIds.size,
            )
            // The box stays put while a search runs: a query that matches nobody must not take away
            // the very field that is being typed into.
            if (dialog.hasFriends || dialog.isFriendsLoading) {
                FriendSearchField(state = searchState, enabled = !dialog.isCreating)
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                CreateGroupFriendPicker(dialog = dialog, onAction = onAction)
            }
            MetoPrimaryButton(
                text = stringResource(Res.string.groups_create_group),
                onClick = { onAction(GroupsAction.ConfirmCreate) },
                enabled = canCreate,
                loading = dialog.isCreating,
                modifier = Modifier.padding(bottom = MetoSpacing.lg),
            )
        }
    }
}

@Composable
private fun GroupNameField(value: String, enabled: Boolean, onValueChange: (String) -> Unit) {
    val state = rememberTextFieldState(initialText = value)
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    OnTextEdited(state) { onValueChange(state.text.toString()) }
    val keyboard = LocalSoftwareKeyboardController.current
    MetoTextField(
        state = state,
        label = stringResource(Res.string.groups_group_name),
        supportingText = stringResource(Res.string.groups_group_name_hint),
        enabled = enabled,
        leadingIcon = MetoIcons.Groups,
        keyboardOptions = GroupNameKeyboardOptions,
        onKeyboardAction = { keyboard?.hide() },
        inputTransformation = GroupNameInputTransformation,
    )
}

@Composable
private fun CreateGroupFriendPicker(dialog: GroupDialogUi.Create, onAction: (GroupsAction) -> Unit) {
    when {
        dialog.isFriendsLoading && dialog.friends.isEmpty() -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(Modifier.size(MetoSpacing.xl), strokeWidth = MetoSpacing.xxs)
        }

        // Nothing to list: with a query running it means the search found nobody, without one it
        // means there are no friends yet.
        dialog.friends.isEmpty() -> Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
        ) {
            Text(
                text = stringResource(
                    if (dialog.friendQuery.isBlank()) Res.string.groups_friends_empty
                    else Res.string.groups_search_no_results,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
        }

        else -> {
            val listState = rememberLazyListState()
            LoadMoreNearEnd(
                listState = listState,
                canLoadMore = dialog.canLoadMoreFriends,
                status = dialog.friendLoadMoreStatus,
                onLoadMore = { onAction(GroupsAction.LoadMoreFriends) },
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                items(
                    items = dialog.friends,
                    key = GroupFriendUi::id,
                    contentType = { CONTENT_TYPE_FRIEND },
                ) { friend ->
                    GroupFriendSelectionRow(
                        friend = friend,
                        selected = friend.id in dialog.selectedFriendIds,
                        enabled = !dialog.isCreating,
                        onClick = { onAction(GroupsAction.ToggleCreateFriend(friend.id)) },
                    )
                }
                if (dialog.friendLoadMoreStatus != LoadMoreStatus.Idle) {
                    item(key = KEY_LOAD_MORE, contentType = { CONTENT_TYPE_LOAD_MORE }) {
                        LoadMoreFooter(
                            status = dialog.friendLoadMoreStatus,
                            onRetry = { onAction(GroupsAction.RetryLoadMoreFriends) },
                        )
                    }
                } else if (dialog.canLoadMoreFriends) {
                    item(key = KEY_LOAD_MORE, contentType = { CONTENT_TYPE_LOAD_MORE }) {
                        FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
                    }
                }
            }
        }
    }
}
