package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_action_sign_out
import com.metoly.metochat.feature.conversations.impl.resources.conversations_default_name
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty
import com.metoly.metochat.feature.conversations.impl.resources.conversations_greeting
import com.metoly.metochat.feature.conversations.impl.resources.conversations_signed_in_as
import com.metoly.metochat.feature.conversations.impl.resources.conversations_title
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun ConversationsDestination(viewModel: ConversationsViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ConversationsScreen(state = state, onAction = viewModel::onAction)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationsScreen(
    state: ConversationsUiState,
    onAction: (ConversationsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = { CenterAlignedTopAppBar(title = { Text(stringResource(Res.string.conversations_title)) }) },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(MetoSpacing.xl),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            ) {
                Text(
                    text = stringResource(
                        Res.string.conversations_greeting,
                        state.displayName ?: stringResource(Res.string.conversations_default_name),
                    ),
                    style = MaterialTheme.typography.headlineSmall,
                )
                state.email?.let { email ->
                    Text(
                        text = stringResource(Res.string.conversations_signed_in_as, email),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(Res.string.conversations_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { onAction(ConversationsAction.SignOutClicked) },
                    enabled = !state.isSigningOut,
                ) {
                    Text(stringResource(Res.string.conversations_action_sign_out))
                }
            }
        }
    }
}
