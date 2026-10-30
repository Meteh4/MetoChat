@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.userinvite

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_now_friends
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_request_sent
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_unknown
import com.metoly.metochat.feature.contacts.impl.resources.invite_action_open_add_friend
import com.metoly.metochat.feature.contacts.impl.resources.invite_action_retry
import com.metoly.metochat.feature.contacts.impl.resources.invite_action_send_request
import com.metoly.metochat.feature.contacts.impl.resources.invite_action_view_my_code
import com.metoly.metochat.feature.contacts.impl.resources.invite_already_friends
import com.metoly.metochat.feature.contacts.impl.resources.invite_failed_title
import com.metoly.metochat.feature.contacts.impl.resources.invite_invalid_body
import com.metoly.metochat.feature.contacts.impl.resources.invite_invalid_title
import com.metoly.metochat.feature.contacts.impl.resources.invite_is_me_body
import com.metoly.metochat.feature.contacts.impl.resources.invite_is_me_title
import com.metoly.metochat.feature.contacts.impl.resources.invite_loading
import com.metoly.metochat.feature.contacts.impl.resources.invite_not_found_body
import com.metoly.metochat.feature.contacts.impl.resources.invite_not_found_title
import com.metoly.metochat.feature.contacts.impl.resources.invite_request_sent
import com.metoly.metochat.feature.contacts.impl.resources.invite_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.invite_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.message.message
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun UserInviteDestination(
    handle: String,
    onOpenMyQrCode: () -> Unit,
    onOpenAddFriend: () -> Unit,
    viewModel: UserInviteViewModel = koinViewModel { parametersOf(handle) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    ObserveAsEvents(viewModel.effects) { effect ->
        scope.launch {
            when (effect) {
                is UserInviteEffect.RequestSent -> toastState.show(
                    getString(Res.string.add_friend_message_request_sent, effect.handle),
                    MetoToastKind.Success,
                )
                is UserInviteEffect.NowFriends -> toastState.show(
                    getString(Res.string.add_friend_message_now_friends, effect.handle),
                    MetoToastKind.Success,
                )
                is UserInviteEffect.ShowInfo -> toastState.show(
                    getString(effect.reason.message()),
                    MetoToastKind.Info,
                )
                is UserInviteEffect.ShowError -> toastState.show(
                    getString(effect.error.message()),
                    MetoToastKind.Error,
                )
            }
        }
    }
    UserInviteScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onOpenMyQrCode = onOpenMyQrCode,
        onOpenAddFriend = onOpenAddFriend,
    )
}

/** A scanned/tapped identity is always shown for confirmation; a deep link never sends by itself. */
@Composable
internal fun UserInviteScreen(
    state: UserInviteUiState,
    toastState: MetoToastState,
    onAction: (UserInviteAction) -> Unit,
    onOpenMyQrCode: () -> Unit,
    onOpenAddFriend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ContactsSheetLayout(
        title = stringResource(Res.string.invite_title),
        subtitle = stringResource(Res.string.invite_subtitle),
        toastState = toastState,
        modifier = modifier,
    ) {
        val motion = MaterialTheme.motionScheme
        val scrollState = rememberScrollState()
        LaunchedEffect(state.status) { scrollState.scrollTo(0) }
        AnimatedContent(
            targetState = state.status,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scrollState)
                .padding(bottom = MetoSpacing.xxxl),
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.96f))
            },
            contentAlignment = Alignment.TopCenter,
            label = "userInviteStatus",
        ) { status ->
            when (status) {
                InviteLoadStatus.Loading -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    MetoLoadingIndicator(label = stringResource(Res.string.invite_loading))
                }
                InviteLoadStatus.Ready -> state.user?.let { user ->
                    InviteConfirmation(
                        user = user,
                        requestStatus = state.requestStatus,
                        onSend = { onAction(UserInviteAction.SendRequestClicked) },
                    )
                }
                InviteLoadStatus.Invalid -> InviteEmptyState(
                    title = stringResource(Res.string.invite_invalid_title),
                    body = stringResource(Res.string.invite_invalid_body),
                    action = { OpenAddFriendButton(onClick = onOpenAddFriend) },
                )
                InviteLoadStatus.NotFound -> InviteEmptyState(
                    title = stringResource(Res.string.invite_not_found_title),
                    body = stringResource(Res.string.invite_not_found_body, state.handle?.let { "@$it" }.orEmpty()),
                    action = { OpenAddFriendButton(onClick = onOpenAddFriend) },
                )
                InviteLoadStatus.IsMe -> InviteEmptyState(
                    title = stringResource(Res.string.invite_is_me_title),
                    body = stringResource(Res.string.invite_is_me_body),
                    action = {
                        MetoPrimaryButton(
                            text = stringResource(Res.string.invite_action_view_my_code),
                            onClick = onOpenMyQrCode,
                            icon = { Icon(painterResource(MetoIcons.QrCode), contentDescription = null) },
                        )
                    },
                )
                InviteLoadStatus.Failed -> InviteEmptyState(
                    title = stringResource(Res.string.invite_failed_title),
                    body = stringResource(state.error?.message() ?: Res.string.contacts_error_unknown),
                    action = {
                        MetoSecondaryButton(
                            text = stringResource(Res.string.invite_action_retry),
                            onClick = { onAction(UserInviteAction.RetryClicked) },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun InviteConfirmation(
    user: ContactUi,
    requestStatus: InviteRequestStatus,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(top = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
    ) {
        UserTile(
            title = user.displayName,
            avatarUrl = user.avatarUrl,
            userId = user.id,
            supportingText = user.handle,
        )
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            targetState = requestStatus,
            transitionSpec = {
                (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec())) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()))
            },
            label = "inviteRequestStatus",
        ) { shownStatus ->
            when (shownStatus) {
                InviteRequestStatus.NotSent -> MetoPrimaryButton(
                    text = stringResource(Res.string.invite_action_send_request),
                    onClick = onSend,
                    icon = { Icon(painterResource(MetoIcons.PersonAdd), contentDescription = null) },
                )
                InviteRequestStatus.Sending -> MetoPrimaryButton(
                    text = stringResource(Res.string.invite_action_send_request),
                    onClick = {},
                    loading = true,
                )
                InviteRequestStatus.RequestSent -> MetoPrimaryButton(
                    text = stringResource(Res.string.invite_request_sent),
                    onClick = {},
                    enabled = false,
                    icon = { Icon(painterResource(MetoIcons.CheckCircle), contentDescription = null) },
                )
                InviteRequestStatus.Friends -> MetoPrimaryButton(
                    text = stringResource(Res.string.invite_already_friends),
                    onClick = {},
                    enabled = false,
                    icon = { Icon(painterResource(MetoIcons.CheckCircle), contentDescription = null) },
                )
            }
        }
    }
}

@Composable
private fun OpenAddFriendButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    MetoPrimaryButton(
        text = stringResource(Res.string.invite_action_open_add_friend),
        onClick = onClick,
        modifier = modifier,
        icon = { Icon(painterResource(MetoIcons.PersonAdd), contentDescription = null) },
    )
}

@Composable
private fun InviteEmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    MetoEmptyState(
        icon = MetoIcons.QrCode,
        title = title,
        body = body,
        modifier = modifier.fillMaxWidth().padding(top = MetoSpacing.xxl),
        action = action,
    )
}
