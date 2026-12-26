@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.blocked

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.LocalMetoToastState
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoToastAction
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_action_cancel
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_action_unblock
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_confirm_body
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_confirm_title
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_count
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_notice
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_title
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_toast_restored
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_toast_unblocked
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_toast_undo
import com.metoly.metochat.feature.profile.impl.ui.ProfileSectionColors
import com.metoly.metochat.feature.profile.impl.ui.ProfileSheetHeader
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private const val SHEET_HEIGHT_FRACTION = 0.9f

/**
 * The Profile tab's "Blocked accounts" glass sheet (ADR 0029 §3).
 *
 * Professional messengers keep this list under Privacy/Settings: an avatar row per person, an
 * Unblock control on the row, an empty state, and no notification to the person unblocked. Here
 * the list is a keyset-paged `LazyColumn` inside the app's modal sheet, a short confirmation
 * before a safety decision is reversed, and a toast with an Undo once the row has gone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileBlockedUsersSheet(
    viewModel: BlockedUsersViewModel,
    onDismiss: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loadMoreStatus by viewModel.loadMoreStatus.collectAsStateWithLifecycle()
    // The sheet hosts the screen's toast state itself (R-COMP-43), so the Undo is seen above the
    // glass. A standalone preview has no ambient state and simply keeps its own.
    val fallbackToasts = rememberMetoToastState()
    val toastState = LocalMetoToastState.current ?: fallbackToasts
    val haptics = rememberMetoHaptics()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { viewModel.onAction(BlockedUsersAction.Open) }
    ObserveAsEvents(viewModel.effects) { effect ->
        // `getString` and `show` are suspend; the effect collector itself is not (UiEffects.kt).
        scope.launch {
            when (effect) {
                is BlockedUsersEffect.Unblocked -> toastState.show(
                    message = getString(Res.string.profile_blocked_toast_unblocked, effect.user.name),
                    kind = MetoToastKind.Success,
                    action = MetoToastAction(
                        label = getString(Res.string.profile_blocked_toast_undo),
                        onAction = { viewModel.onAction(BlockedUsersAction.Undo(effect.user)) },
                    ),
                )
                is BlockedUsersEffect.Restored -> toastState.show(
                    message = getString(Res.string.profile_blocked_toast_restored, effect.user.name),
                    kind = MetoToastKind.Success,
                )
                is BlockedUsersEffect.Failed -> toastState.show(
                    message = getString(effect.error.message()),
                    kind = MetoToastKind.Error,
                )
            }
        }
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        BlockedUsersSheetContent(
            state = state,
            loadMoreStatus = loadMoreStatus,
            onAction = { action ->
                if (action is BlockedUsersAction.UnblockClicked) haptics.selectionChanged()
                viewModel.onAction(action)
            },
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .fillMaxHeight(SHEET_HEIGHT_FRACTION)
                .padding(horizontal = MetoSpacing.lg),
        )
    }

    state.confirmation?.let { user ->
        MetoAlertDialog(
            onDismissRequest = { viewModel.onAction(BlockedUsersAction.DismissConfirmation) },
            title = stringResource(Res.string.profile_blocked_confirm_title, user.name),
            body = stringResource(Res.string.profile_blocked_confirm_body),
            icon = MetoIcons.Block,
            tint = ProfileSectionColors.Security,
            confirm = MetoDialogAction(
                text = stringResource(Res.string.profile_blocked_action_unblock),
                onClick = { viewModel.onAction(BlockedUsersAction.ConfirmUnblock) },
            ),
            dismiss = MetoDialogAction(
                text = stringResource(Res.string.profile_action_cancel),
                onClick = { viewModel.onAction(BlockedUsersAction.DismissConfirmation) },
            ),
        )
    }
}

/** The sheet's body: header, the privacy note, and one of the list's five states. */
@Composable
internal fun BlockedUsersSheetContent(
    state: BlockedUsersUiState,
    loadMoreStatus: LoadMoreStatus,
    onAction: (BlockedUsersAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        ProfileSheetHeader(
            title = stringResource(Res.string.profile_blocked_title),
            subtitle = stringResource(Res.string.profile_blocked_subtitle),
        )
        if (state.isLoaded && state.loadError == null) {
            Text(
                text = pluralStringResource(
                    Res.plurals.profile_blocked_count,
                    state.users.size,
                    state.users.size,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = ProfileSectionColors.readableOnSurface(ProfileSectionColors.Security),
                modifier = Modifier.padding(top = MetoSpacing.sm),
            )
        }
        Spacer(Modifier.height(MetoSpacing.sm))
        Row(
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Lock),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp).size(16.dp),
            )
            Text(
                text = stringResource(Res.string.profile_blocked_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(MetoSpacing.md))
        BlockedUsersList(
            state = state,
            loadMoreStatus = loadMoreStatus,
            onAction = onAction,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

