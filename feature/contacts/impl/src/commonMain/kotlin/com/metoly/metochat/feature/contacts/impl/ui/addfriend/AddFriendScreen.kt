@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastAction
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.invite.UserInviteLink
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.core.ui.clipboard.showsSystemCopyConfirmation
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.permission.rememberAppSettingsOpener
import com.metoly.metochat.core.ui.user.UserTilePlaceholder
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_open_settings
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_search
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_hint_camera_denied
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_hint_not_an_invite_code
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_hint_scan_unavailable
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_me_section_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_now_friends
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_request_rejected
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_request_sent
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_qr_section_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_scanner_cancel
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_scanner_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_scanner_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_search_section_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_username_copied
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.component.FoundUserItem
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.component.IncomingRequestItem
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.component.InviteActionsRow
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSectionHeader
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.message.message
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val PLACEHOLDER_COUNT = 3
private const val CONTENT_TYPE_CAPTION = "caption"
private const val CONTENT_TYPE_USER = "user"
private const val CONTENT_TYPE_ACTIONS = "actions"
private const val CONTENT_TYPE_FIELD = "field"
private const val CONTENT_TYPE_EMPTY = "empty"
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_REQUEST = "request"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_INTRO = "intro"
private const val KEY_ME_CAPTION = "me_caption"
private const val KEY_ME = "me"
private const val KEY_QR_CAPTION = "qr_caption"
private const val KEY_QR_ACTIONS = "qr_actions"
private const val KEY_SEARCH_CAPTION = "search_caption"
private const val KEY_SEARCH_FIELD = "search_field"
private const val KEY_FOUND = "found"
private const val KEY_INCOMING_CAPTION = "incoming_caption"
private const val KEY_INCOMING_EMPTY = "incoming_empty"
private const val KEY_LOAD_MORE = "load_more"

@Composable
internal fun AddFriendDestination(
    onMyQrCodeClick: () -> Unit,
    onOpenInvite: (String) -> Unit,
    viewModel: AddFriendViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nicknameState = rememberTextFieldState()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val openSettings = rememberAppSettingsOpener()

    OnTextEdited(nicknameState) { viewModel.onAction(AddFriendAction.NicknameEdited) }
    ObserveAsEvents(viewModel.effects) { effect ->
        scope.launch {
            when (effect) {
                is AddFriendEffect.RequestSent ->
                    toastState.show(
                        getString(Res.string.add_friend_message_request_sent, effect.nickname),
                        MetoToastKind.Success,
                    )
                is AddFriendEffect.NowFriends ->
                    toastState.show(
                        getString(Res.string.add_friend_message_now_friends, effect.nickname),
                        MetoToastKind.Success,
                    )
                AddFriendEffect.RequestRejected ->
                    toastState.show(getString(Res.string.add_friend_message_request_rejected))
                is AddFriendEffect.ShowInfo ->
                    toastState.show(getString(effect.reason.message()), MetoToastKind.Info)
                is AddFriendEffect.ShowError -> toastState.show(getString(effect.error.message()), MetoToastKind.Error)
                is AddFriendEffect.OpenInvite -> onOpenInvite(effect.handle)
                AddFriendEffect.InvalidQrCode ->
                    toastState.show(getString(Res.string.add_friend_hint_not_an_invite_code), MetoToastKind.Error)
                AddFriendEffect.ScanPermissionDenied -> toastState.show(
                    message = getString(Res.string.add_friend_hint_camera_denied),
                    kind = MetoToastKind.Error,
                    action = openSettings?.let { open ->
                        MetoToastAction(label = getString(Res.string.add_friend_action_open_settings), onAction = open)
                    },
                )
                AddFriendEffect.ScanUnavailable ->
                    toastState.show(getString(Res.string.add_friend_hint_scan_unavailable), MetoToastKind.Error)
            }
        }
    }

    AddFriendScreen(
        state = state,
        nicknameState = nicknameState,
        toastState = toastState,
        onAction = viewModel::onAction,
        onMyQrCodeClick = onMyQrCodeClick,
    )
}

/**
 * The sheet that makes friends: search and the found person, the user's own handle and QR actions,
 * then incoming requests with their answers. All sections share one scrollable sheet.
 */
@Composable
internal fun AddFriendScreen(
    state: AddFriendUiState,
    nicknameState: TextFieldState,
    toastState: MetoToastState,
    onAction: (AddFriendAction) -> Unit,
    onMyQrCodeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val search = state.search
    val incoming = state.incomingRequests
    val queryHandle by remember(nicknameState) {
        derivedStateOf { UserInviteLink.parse(nicknameState.text.toString()) }
    }
    // The result belongs to what is in the field: once the text moves on, the old person goes.
    val foundUser = search.foundUser?.takeIf { found ->
        !search.isSearching && UserInviteLink.parse(found.user.nickname) == queryHandle
    }
    val submitSearch = {
        // The result shows under the field, where the keyboard would cover it.
        keyboard?.hide()
        onAction(AddFriendAction.SearchClicked(nicknameState.text.toString()))
    }
    // The native scanner sheet lives outside Compose: pass the theme and resource copy across.
    val accentArgb = MaterialTheme.colorScheme.primary.toArgb().toLong()
    val scannerTitle = stringResource(Res.string.add_friend_scanner_title)
    val scannerSubtitle = stringResource(Res.string.add_friend_scanner_subtitle)
    val scannerCancel = stringResource(Res.string.add_friend_scanner_cancel)
    val scanQrCode = remember(accentArgb, scannerTitle, scannerSubtitle, scannerCancel, onAction) {
        {
            onAction(
                AddFriendAction.ScanQrCodeClicked(
                    accentArgb = accentArgb,
                    title = scannerTitle,
                    subtitle = scannerSubtitle,
                    cancelLabel = scannerCancel,
                ),
            )
        }
    }
    val copyUsername = { username: String ->
        scope.launch {
            clipboard.setClipEntry(plainTextClipEntry(username))
            if (showsSystemCopyConfirmation) {
                haptics.success()
            } else {
                toastState.show(getString(Res.string.add_friend_username_copied), MetoToastKind.Success)
            }
        }
        Unit
    }

    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = incoming.canLoadMore && !incoming.isLoading,
        status = incoming.loadMoreStatus,
        onLoadMore = { onAction(AddFriendAction.LoadMoreRequests) },
    )

    ContactsSheetLayout(
        toastState = toastState,
        modifier = modifier,
    ) {
        AddFriendList(
            state = state,
            nicknameState = nicknameState,
            listState = listState,
            foundUser = foundUser,
            onSearch = submitSearch,
            onCopyUsername = copyUsername,
            onMyQrCodeClick = onMyQrCodeClick,
            onScanQrCodeClick = scanQrCode,
            onAction = onAction,
        )
    }
}

/** One scrollable column: search, sharing and incoming requests with their pager. */
@Composable
private fun AddFriendList(
    state: AddFriendUiState,
    nicknameState: TextFieldState,
    listState: LazyListState,
    foundUser: FoundUserUi?,
    onSearch: () -> Unit,
    onCopyUsername: (String) -> Unit,
    onMyQrCodeClick: () -> Unit,
    onScanQrCodeClick: () -> Unit,
    onAction: (AddFriendAction) -> Unit,
) {
    val search = state.search
    val incoming = state.incomingRequests
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(bottom = MetoSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        item(key = KEY_INTRO, contentType = CONTENT_TYPE_CAPTION) {
            AddFriendIntro()
        }
        item(key = KEY_SEARCH_CAPTION, contentType = CONTENT_TYPE_CAPTION) {
            ContactsSectionHeader(stringResource(Res.string.add_friend_search_section_title))
        }
        item(key = KEY_SEARCH_FIELD, contentType = CONTENT_TYPE_FIELD) {
            MetoGlassSurface(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                ) {
                    UsernameSearchField(state = nicknameState, error = search.nicknameError, onSearch = onSearch)
                    MetoPrimaryButton(
                        text = stringResource(Res.string.add_friend_action_search),
                        onClick = onSearch,
                        loading = search.isSearching,
                        icon = { Icon(painterResource(MetoIcons.Search), contentDescription = null) },
                    )
                }
            }
        }
        if (foundUser != null) {
            item(key = KEY_FOUND, contentType = CONTENT_TYPE_USER) {
                FoundUserItem(
                    foundUser = foundUser,
                    sendEnabled = true,
                    onSendRequestClick = { onAction(AddFriendAction.SendRequestClicked) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
        val me = state.me
        if (me != null) {
            item(key = KEY_ME_CAPTION, contentType = CONTENT_TYPE_CAPTION) {
                ContactsSectionHeader(stringResource(Res.string.add_friend_me_section_title))
            }
            item(key = KEY_ME, contentType = CONTENT_TYPE_USER) {
                MyUsernameTile(me = me, onCopy = { onCopyUsername(me.nickname) }, modifier = Modifier.animateItem())
            }
        }
        item(key = KEY_QR_CAPTION, contentType = CONTENT_TYPE_CAPTION) {
            ContactsSectionHeader(
                title = stringResource(Res.string.add_friend_qr_section_title),
                modifier = Modifier.animateItem(),
            )
        }
        item(key = KEY_QR_ACTIONS, contentType = CONTENT_TYPE_ACTIONS) {
            MetoGlassSurface(modifier = Modifier.fillMaxWidth().animateItem()) {
                InviteActionsRow(
                    canScan = state.canScanQrCode,
                    onMyCodeClick = onMyQrCodeClick,
                    onScanClick = onScanQrCodeClick,
                    modifier = Modifier.padding(vertical = MetoSpacing.md),
                )
            }
        }
        item(key = KEY_INCOMING_CAPTION, contentType = CONTENT_TYPE_CAPTION) {
            ContactsSectionHeader(
                title = stringResource(Res.string.add_friend_incoming_title),
                modifier = Modifier.animateItem(),
                count = incoming.requests.size.takeUnless {
                    incoming.isLoading ||
                        (incoming.requests.isEmpty() && (incoming.canLoadMore || incoming.loadMoreStatus != LoadMoreStatus.Idle))
                },
            )
        }
        incomingRequests(incoming = incoming, onAction = onAction)
    }
}

/** The sheet's subject is visible while scrolling, alongside the first action. */
@Composable
private fun AddFriendIntro() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.xs, bottom = MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoIconDisc(
            icon = MetoIcons.PersonAdd,
            tint = MaterialTheme.colorScheme.primary,
            size = MetoSpacing.floatingActionButtonSize,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(stringResource(Res.string.add_friend_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(Res.string.add_friend_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The incoming requests part of the sheet: empty tiles, the word that there are none, or the tiles. */
private fun LazyListScope.incomingRequests(
    incoming: IncomingRequestsUiState,
    onAction: (AddFriendAction) -> Unit,
) {
    when {
        incoming.isLoading -> items(
            count = PLACEHOLDER_COUNT,
            key = { index -> "incoming_placeholder_$index" },
            contentType = { CONTENT_TYPE_PLACEHOLDER },
        ) {
            UserTilePlaceholder()
        }

        incoming.requests.isEmpty() -> item(key = KEY_INCOMING_EMPTY, contentType = CONTENT_TYPE_EMPTY) {
            EmptyIncomingRequests(
                loadMoreStatus = incoming.loadMoreStatus,
                canLoadMore = incoming.canLoadMore,
                onLoadMore = { onAction(AddFriendAction.LoadMoreRequests) },
                onRetry = { onAction(AddFriendAction.RetryLoadMoreRequests) },
                modifier = Modifier.animateItem(),
            )
        }

        else -> {
            items(items = incoming.requests, key = { it.id }, contentType = { CONTENT_TYPE_REQUEST }) { request ->
                IncomingRequestItem(
                    request = request,
                    onRespond = { accept -> onAction(AddFriendAction.RespondClicked(request.id, accept)) },
                    modifier = Modifier.animateItem(),
                )
            }
            if (incoming.loadMoreStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = incoming.loadMoreStatus,
                        onRetry = { onAction(AddFriendAction.RetryLoadMoreRequests) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}
