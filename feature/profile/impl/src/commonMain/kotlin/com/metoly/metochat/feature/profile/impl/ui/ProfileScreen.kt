package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_action_cancel
import com.metoly.metochat.feature.profile.impl.resources.profile_action_sign_out
import com.metoly.metochat.feature.profile.impl.resources.profile_error_sign_out
import com.metoly.metochat.feature.profile.impl.resources.profile_sign_out_body
import com.metoly.metochat.feature.profile.impl.resources.profile_sign_out_title
import com.metoly.metochat.feature.profile.impl.resources.profile_title
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private val AvatarSize = 96.dp

@Composable
internal fun ProfileDestination(viewModel: ProfileViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            ProfileEffect.SignOutFailed -> scope.launch { toastState.show(getString(Res.string.profile_error_sign_out), MetoToastKind.Error) }
        }
    }

    ProfileScreen(state = state, toastState = toastState, onAction = viewModel::onAction)
}

/** The "Profile" tab. Placeholder: who is signed in, plus log out. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileScreen(
    state: ProfileUiState,
    toastState: MetoToastState,
    onAction: (ProfileAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bottomBarInset = LocalMetoBottomBarInset.current
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(Res.string.profile_title)) }) },
        // The bottom inset is covered by Home's navigation bar (LocalMetoBottomBarInset).
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(bottom = bottomBarInset)) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = MetoSpacing.formMaxWidth)
                    .fillMaxWidth()
                    .padding(MetoSpacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                MetoAvatar(imageUrl = state.avatarUrl, contentDescription = null, size = AvatarSize)
                Spacer(Modifier.height(MetoSpacing.sm))
                state.nickname?.let { Text(text = it, style = MaterialTheme.typography.titleLarge) }
                state.fullName?.let {
                    Text(text = it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.email?.let {
                    Text(text = it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(MetoSpacing.xl))
                MetoSecondaryButton(
                    text = stringResource(Res.string.profile_action_sign_out),
                    onClick = { onAction(ProfileAction.SignOutClicked) },
                    loading = state.isSigningOut,
                    icon = { Icon(painter = painterResource(MetoIcons.Logout), contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            MetoToastHost(
                state = toastState,
                modifier = Modifier.align(Alignment.BottomCenter).padding(MetoSpacing.md),
            )
        }
    }
    if (state.isSignOutConfirmationVisible) {
        SignOutConfirmationDialog(
            onConfirm = { onAction(ProfileAction.SignOutConfirmed) },
            onDismiss = { onAction(ProfileAction.SignOutDismissed) },
        )
    }
}

@Composable
private fun SignOutConfirmationDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.Logout), contentDescription = null) },
        title = { Text(stringResource(Res.string.profile_sign_out_title)) },
        text = { Text(stringResource(Res.string.profile_sign_out_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.profile_action_sign_out))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.profile_action_cancel)) }
        },
    )
}
