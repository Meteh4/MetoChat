package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_cancel
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave_confirm
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_body
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_title
import com.metoly.metochat.feature.groups.impl.resources.groups_title
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun GroupsDestination(
    onOpenChat: (conversationId: String) -> Unit,
    viewModel: GroupsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is GroupsEffect.OpenChat -> onOpenChat(effect.conversationId)
            is GroupsEffect.ShowGroupError -> scope.launch {
                toastState.show(getString(effect.error.message()), MetoToastKind.Error)
            }
            is GroupsEffect.ShowFriendError -> scope.launch {
                toastState.show(getString(effect.error.groupsMessage()), MetoToastKind.Error)
            }
        }
    }

    GroupsScreen(
        state = state,
        toastState = toastState,
        onOpenChat = onOpenChat,
        onAction = viewModel::onAction,
    )
}

/** The Groups tab: offline-first group list and entry points for chat and group management. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupsScreen(
    state: GroupsUiState,
    toastState: MetoToastState,
    onOpenChat: (conversationId: String) -> Unit,
    onAction: (GroupsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bottomBarInset = LocalMetoBottomBarInset.current
    val backdrop = rememberMetoBackdropState()
    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                TopAppBar(title = { Text(stringResource(Res.string.groups_title)) })
                OfflineBanner(isOffline = state.isOffline)
            }
        },
        floatingActionButton = {
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                MetoGlassFab(
                    onClick = { onAction(GroupsAction.CreateClicked) },
                    modifier = Modifier.padding(bottom = bottomBarInset),
                    shape = CircleShape,
                    size = MetoSpacing.floatingActionButtonSize,
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Add),
                        contentDescription = stringResource(Res.string.groups_create_group),
                    )
                }
            }
        },
        // Home's navigation bar covers the bottom inset.
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Top,
        ),
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val contentPadding = PaddingValues(
            start = innerPadding.calculateStartPadding(layoutDirection) + MetoSpacing.lg,
            top = innerPadding.calculateTopPadding() + MetoSpacing.sm,
            end = innerPadding.calculateEndPadding(layoutDirection) + MetoSpacing.lg,
            bottom = bottomBarInset + MetoSpacing.lg,
        )
        Box(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
                GroupList(
                    state = state,
                    contentPadding = contentPadding,
                    onOpenChat = onOpenChat,
                    onAction = onAction,
                )
            }
            MetoToastHost(
                state = toastState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomBarInset + MetoSpacing.md)
                    .padding(horizontal = MetoSpacing.lg),
            )
        }
    }

    when (val dialog = state.dialog) {
        is GroupDialogUi.Create -> CreateGroupDialog(dialog, onAction)
        is GroupDialogUi.Manage -> ManageGroupDialog(dialog, onAction)
        is GroupDialogUi.ConfirmLeave -> AlertDialog(
            onDismissRequest = { onAction(GroupsAction.DismissDialog) },
            title = {
                Text(
                    stringResource(
                        Res.string.groups_leave_title,
                        dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
                    ),
                )
            },
            text = { Text(stringResource(Res.string.groups_leave_body)) },
            confirmButton = {
                TextButton(
                    onClick = { onAction(GroupsAction.ConfirmLeave) },
                    enabled = !dialog.isLeaving,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    if (dialog.isLeaving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(Res.string.groups_action_leave_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { onAction(GroupsAction.DismissDialog) }, enabled = !dialog.isLeaving) {
                    Text(stringResource(Res.string.groups_action_cancel))
                }
            },
        )
        null -> Unit
    }
}
