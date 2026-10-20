@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.component.MetoTextField
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_empty_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_no_match_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_no_results
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_search_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_search_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_title
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun ForwardMessagesDestination(
    sourceConversationId: String,
    sourceMessageId: String,
    onDismiss: () -> Unit,
    onForwarded: (String) -> Unit,
    onShowError: (String) -> Unit,
    viewModel: ForwardViewModel = org.koin.compose.viewmodel.koinViewModel {
        org.koin.core.parameter.parametersOf(sourceConversationId, sourceMessageId)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val haptics = rememberMetoHaptics()

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ForwardEffect.Forwarded -> {
                    val current = viewModel.state.value
                    val title = current.targets.firstOrNull { it.conversationId == effect.targetConversationId }?.title
                        ?: effect.targetConversationId
                    scope.launch {
                        haptics.success()
                        toastState.show(getString(Res.string.chat_forward_success, title), MetoToastKind.Success)
                    }
                    // Brief pause so the toast is visible before the sheet dismisses.
                    kotlinx.coroutines.delay(400)
                    onForwarded(effect.targetConversationId)
                }
                is ForwardEffect.ShowError -> {
                    scope.launch { toastState.show(effect.message, MetoToastKind.Error) }
                    onShowError(effect.message)
                }
            }
        }
    }

    ForwardMessagesScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForwardMessagesScreen(
    state: ForwardUiState,
    toastState: MetoToastState,
    onAction: (ForwardAction) -> Unit,
    onDismiss: () -> Unit = {},
) {
    val searchState = rememberTextFieldState(state.query)
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .distinctUntilChanged()
            .collect { onAction(ForwardAction.QueryChanged(it)) }
    }

    // Same sheet language as CreateChat / People sheet (ADR 0005 §8): glass chrome, 92% height,
    // title + subtitle, search field, offline banner, and filtered list.
    Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                Text(text = stringResource(Res.string.chat_forward_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = stringResource(Res.string.chat_forward_search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OfflineBanner(isOffline = state.isOffline)

            MetoTextField(
                state = searchState,
                label = stringResource(Res.string.chat_forward_search_placeholder),
                leadingIcon = MetoIcons.Search,
                modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xs),
            )

            when {
                state.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                state.filteredTargets.isEmpty() && state.query.isNotBlank() -> {
                    EmptyState(
                        title = stringResource(Res.string.chat_forward_no_results),
                        hint = stringResource(Res.string.chat_forward_no_match_hint),
                    )
                }
                state.filteredTargets.isEmpty() && state.targets.isEmpty() -> {
                    EmptyState(
                        title = stringResource(Res.string.chat_forward_empty),
                        hint = stringResource(Res.string.chat_forward_empty_hint),
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = MetoSpacing.xl),
                        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                    ) {
                        items(
                            items = state.filteredTargets,
                            key = { it.conversationId },
                            contentType = { "forward-target" },
                        ) { target ->
                            ForwardTargetRow(
                                target = target,
                                isForwarding = state.isForwarding && state.forwardingTargetId == target.conversationId,
                                onClick = { onAction(ForwardAction.SelectTarget(target.conversationId)) },
                            )
                        }
                    }
                }
            }
            if (state.error != null) {
                Text(
                    text = state.error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = MetoSpacing.sm),
                )
            }
        }
        MetoToastHost(
            state = toastState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        )
    }
}

@Composable
private fun ForwardTargetRow(
    target: ForwardTargetUi,
    isForwarding: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = {
            Text(
                text = target.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = target.subtitle?.let { subtitle ->
            { Text(text = subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        leadingContent = {
            if (isForwarding) {
                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            } else {
                MetoAvatar(
                    imageUrl = target.avatarUrl,
                    contentDescription = target.title,
                    imageSource = target.photoPath?.let { com.metoly.metochat.core.model.media.MediaSource.Remote(it) },
                    size = 40.dp,
                )
            }
        },
        trailingContent = {
            Icon(
                painter = painterResource(MetoIcons.Forward),
                contentDescription = "Forward to ${target.title}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isForwarding, onClick = onClick),
    )
}

@Composable
private fun EmptyState(title: String, hint: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(MetoIcons.ChatBubble),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(MetoSpacing.md))
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(MetoSpacing.xs))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
