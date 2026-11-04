@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.metoly.metochat.core.designsystem.component.MetoEditableAvatar
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_choose_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_create_pending_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_create_photo_pending_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_create_photo_description
import com.metoly.metochat.feature.groups.impl.resources.groups_create_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_create_title
import com.metoly.metochat.feature.groups.impl.resources.groups_retry_group
import com.metoly.metochat.feature.groups.impl.resources.groups_retry_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_open_without_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_friends_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name_hint
import org.jetbrains.compose.resources.stringResource

private const val KEY_CREATE_HEADER = "create_group_header"
private const val KEY_CREATE_IDENTITY = "create_group_identity"
private const val KEY_CREATE_CONTROLS = "create_group_controls"
private const val CONTENT_TYPE_HEADER = "create_group_header"
private const val CONTENT_TYPE_IDENTITY = "create_group_identity"
private const val CONTENT_TYPE_CONTROLS = "create_group_controls"

/**
 * The sheet that makes a group: the photo over the name at the top, as the group's settings show
 * them (the photo is optional and waits on the device until the group exists), then the friends —
 * the ones already picked as a strip of avatars, a search box, and the list of check-box tiles —
 * all inside one scrollable [LazyColumn] above the pinned primary button at the bottom so the
 * header and identity scroll out of the way when browsing a large friend list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreateGroupSheet(
    dialog: GroupDialogUi.Create,
    toastState: MetoToastState,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
) {
    val isCreatingState = rememberUpdatedState(dialog.isCreating)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isCreatingState.value || target != SheetValue.Hidden },
    )

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isCreatingState.value) onAction(GroupsAction.DismissDialog) },
        sheetState = sheetState,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .fillMaxHeight(SHEET_CONTENT_HEIGHT)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth(),
        ) {
            CreateGroupContent(
                dialog = dialog,
                onAction = onAction,
                onPickGroupPhoto = onPickGroupPhoto,
                modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
            )
            GroupSheetToast(toastState)
        }
    }
}

@Composable
private fun CreateGroupContent(
    dialog: GroupDialogUi.Create,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val searchState = rememberTextFieldState()
    val listState = rememberLazyListState()
    FriendQueryEffect(state = searchState, onAction = onAction)
    val canCreate = dialog.title.isNotBlank() && dialog.selectedFriendIds.isNotEmpty() && !dialog.isCreating
    val selectionLocked = dialog.isCreating || dialog.isSetupPending
    val emptyText = stringResource(Res.string.groups_friends_empty)

    GroupFriendPickerEffects(
        listState = listState,
        friendsCount = dialog.friends.size,
        isLoading = dialog.isFriendsLoading,
        canLoadMore = dialog.canLoadMoreFriends,
        loadMoreStatus = dialog.friendLoadMoreStatus,
        onAction = onAction,
    )

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = MetoSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            item(key = KEY_CREATE_HEADER, contentType = CONTENT_TYPE_HEADER) {
                GroupSheetHeader(
                    title = stringResource(Res.string.groups_create_title),
                    subtitle = stringResource(when {
                        dialog.isPhotoPending -> Res.string.groups_create_photo_pending_subtitle
                        dialog.isSetupPending -> Res.string.groups_create_pending_subtitle
                        else -> Res.string.groups_create_subtitle
                    }),
                )
            }
            item(key = KEY_CREATE_IDENTITY, contentType = CONTENT_TYPE_IDENTITY) {
                CreateGroupIdentity(
                    dialog = dialog,
                    onAction = onAction,
                    onPickGroupPhoto = onPickGroupPhoto,
                )
            }
            item(key = KEY_CREATE_CONTROLS, contentType = CONTENT_TYPE_CONTROLS) {
                Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                    Column {
                        FriendPickerHeader(
                            title = stringResource(Res.string.groups_choose_friends),
                            selectedCount = dialog.selectedFriendIds.size,
                        )
                        SelectedFriendsStrip(
                            friends = dialog.selectedFriends,
                            enabled = !selectionLocked,
                            onRemove = { onAction(GroupsAction.ToggleCreateFriend(it)) },
                        )
                    }
                    if (dialog.hasFriends || dialog.isFriendsLoading) {
                        FriendSearchField(state = searchState, enabled = !selectionLocked)
                    }
                }
            }
            groupFriendPickerItems(
                friends = dialog.friends,
                selectedFriendIds = dialog.selectedFriendIds,
                isLoading = dialog.isFriendsLoading,
                enabled = !selectionLocked,
                query = dialog.friendQuery,
                emptyText = emptyText,
                canLoadMore = dialog.canLoadMoreFriends,
                loadMoreStatus = dialog.friendLoadMoreStatus,
                onToggle = { onAction(GroupsAction.ToggleCreateFriend(it)) },
                onAction = onAction,
            )
        }
        MetoPrimaryButton(
            text = stringResource(when {
                dialog.isPhotoPending -> Res.string.groups_retry_photo
                dialog.isSetupPending -> Res.string.groups_retry_group
                else -> Res.string.groups_create_group
            }),
            onClick = { onAction(GroupsAction.ConfirmCreate) },
            enabled = canCreate,
            loading = dialog.isCreating,
            modifier = if (dialog.isPhotoPending) Modifier else Modifier.padding(bottom = MetoSpacing.lg),
        )
        if (dialog.isPhotoPending) {
            MetoSecondaryButton(
                text = stringResource(Res.string.groups_open_without_photo),
                onClick = { onAction(GroupsAction.OpenCreatedGroup) },
                enabled = !dialog.isCreating,
                modifier = Modifier.padding(bottom = MetoSpacing.lg),
            )
        }
    }
}

/**
 * What the group will be known by: its (optional) photo over its name, laid out as the group's
 * settings sheet lays them out, with the photo at the size the profile uses.
 */
@Composable
private fun CreateGroupIdentity(
    dialog: GroupDialogUi.Create,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        MetoEditableAvatar(
            onEditClick = onPickGroupPhoto,
            editContentDescription = stringResource(Res.string.groups_create_photo_description),
            enabled = !dialog.isCreating && !dialog.isPhotoPending,
        ) { avatarSize ->
            GroupPhotoAvatar(photoPath = null, size = avatarSize, localUri = dialog.photoUri)
        }
        GroupNameField(
            value = dialog.title,
            enabled = !dialog.isCreating && !dialog.isSetupPending,
            onValueChange = { onAction(GroupsAction.CreateTitleChanged(it)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GroupNameField(
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberTextFieldState(initialText = value)
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    OnTextEdited(state) { onValueChange(state.text.toString()) }
    val keyboard = LocalSoftwareKeyboardController.current
    MetoTextField(
        state = state,
        label = stringResource(Res.string.groups_group_name),
        modifier = modifier,
        supportingText = stringResource(Res.string.groups_group_name_hint),
        enabled = enabled,
        leadingIcon = MetoIcons.Groups,
        keyboardOptions = GroupNameKeyboardOptions,
        onKeyboardAction = { keyboard?.hide() },
        inputTransformation = GroupNameInputTransformation,
    )
}
