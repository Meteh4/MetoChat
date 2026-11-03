@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassTitlePill
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_requested
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_pending_screen
import com.metoly.metochat.feature.groups.impl.resources.groups_info_title
import com.metoly.metochat.feature.groups.impl.resources.groups_info_unavailable
import com.metoly.metochat.feature.groups.impl.resources.groups_navigate_back
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Where the group info screen leads. */
internal class GroupInfoNavigation(
    val onBack: () -> Unit,
    /** The signed-in user left the group: this screen and the chat under it are left. */
    val onLeft: (conversationId: String) -> Unit,
    val onOpenContact: (userId: String) -> Unit,
)

/**
 * The group's info as a screen (ADR 0029), opened from the group chat's header: the settings
 * sheet's overview — photo, name, members, notifications, leaving — with its pages and
 * confirmations over it, served by a [GroupsViewModel] pinned to this group.
 */
@Composable
internal fun GroupInfoDestination(
    conversationId: String,
    navigation: GroupInfoNavigation,
    viewModel: GroupsViewModel = koinViewModel { parametersOf(conversationId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    fun reportError(message: StringResource) {
        scope.launch { toastState.show(getString(message), MetoToastKind.Error) }
    }
    val pickGroupPhoto = rememberGroupPhotoPicker(
        onPicked = { photo -> viewModel.onAction(GroupsAction.GroupPhotoSelected(photo)) },
        onError = ::reportError,
    )
    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is GroupsEffect.LeftGroup -> navigation.onLeft(effect.conversationId)
            GroupsEffect.LeaveRequested -> scope.launch {
                toastState.show(getString(Res.string.groups_leave_requested), MetoToastKind.Info)
            }
            is GroupsEffect.OpenContact -> navigation.onOpenContact(effect.userId)
            // The screen is the group's: no chat opens from here, nothing is created.
            is GroupsEffect.OpenChat, GroupsEffect.ShowGroupPhotoNotUploaded -> Unit
            is GroupsEffect.ShowGroupError -> reportError(effect.error.message())
            is GroupsEffect.ShowFriendError -> reportError(effect.error.groupsMessage())
            is GroupsEffect.ShowMuteError -> reportError(effect.error.muteMessage())
        }
    }
    GroupInfoScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onBack = navigation.onBack,
        onPickGroupPhoto = pickGroupPhoto,
    )
}

/**
 * A dedicated group profile with shared management sheets and confirmations. Nothing to show
 * means the group is gone (left, or the user was removed).
 */
@Composable
internal fun GroupInfoScreen(
    state: GroupsUiState,
    toastState: MetoToastState,
    onAction: (GroupsAction) -> Unit,
    onBack: () -> Unit,
    onPickGroupPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dialog = state.dialog as? GroupDialogUi.Manage
    val backdrop = rememberMetoBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val topInset = with(LocalDensity.current) { topBarHeight.toDp() }
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            GroupInfoContent(
                state = state,
                dialog = dialog,
                toastState = toastState,
                onAction = onAction,
                onPickGroupPhoto = onPickGroupPhoto,
                topInset = topInset,
                backdrop = backdrop,
                modifier = Modifier.fillMaxSize(),
            )
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                GroupInfoTopBar(
                    onBack = onBack,
                    modifier = Modifier.align(Alignment.TopCenter).widthIn(max = MetoSpacing.formMaxWidth)
                        .onSizeChanged { topBarHeight = it.height },
                )
            }
        }
    }
    if (dialog != null) {
        GroupSettingsPages(
            dialog = dialog,
            toastState = toastState,
            onAction = onAction,
            onPickGroupPhoto = onPickGroupPhoto,
        )
    }
}

/** The overview over its backdrop, or why there is none; the toast while no sheet covers it. */
@Composable
private fun GroupInfoContent(
    state: GroupsUiState,
    dialog: GroupDialogUi.Manage?,
    toastState: MetoToastState,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
    topInset: Dp,
    backdrop: MetoBackdropState,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        when {
            dialog != null -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .metoBackdropSource(backdrop),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth).fillMaxWidth()) {
                    GroupInfoOverview(dialog = dialog, onAction = onAction, onPickGroupPhoto = onPickGroupPhoto, topInset = topInset)
                }
            }
            // The relay drops this account's participant row before Commit ACK/activation.
            // Show the honest pending state rather than an unavailable or completed group.
            state.pendingLeave -> Text(
                text = stringResource(Res.string.groups_leave_pending_screen),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(MetoSpacing.xl),
            )
            state.isLoading -> MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
            else -> Text(
                text = stringResource(Res.string.groups_info_unavailable),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(MetoSpacing.xl),
            )
        }
        // A page sheet on top hosts the feedback while it is open (it covers this screen).
        if (dialog == null || dialog.page == GroupSettingsPage.Overview) {
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                GroupSheetToast(toastState)
            }
        }
    }
}

/** The page chrome stays above the scrolling group details. */
@Composable
private fun GroupInfoTopBar(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onBack, tint = MetoGlassDefaults.chromeTint) {
            Icon(painterResource(MetoIcons.ArrowBack), contentDescription = stringResource(Res.string.groups_navigate_back))
        }
        MetoGlassTitlePill(title = stringResource(Res.string.groups_info_title), modifier = Modifier.weight(1f))
    }
}
