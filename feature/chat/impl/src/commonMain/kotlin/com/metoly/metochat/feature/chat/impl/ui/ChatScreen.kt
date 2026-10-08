package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.feature.chat.api.LocationViewerRoute
import com.metoly.metochat.feature.chat.api.MediaViewerRoute
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_scroll_to_bottom
import com.metoly.metochat.feature.chat.impl.resources.chat_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_error_media_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_no_app_for_file
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_permission
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_too_short
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_unavailable
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.attachment.rememberAttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.audio.VoicePlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.rememberVoicePlayback
import com.metoly.metochat.feature.chat.impl.ui.component.ChatTopBar
import com.metoly.metochat.feature.chat.impl.ui.component.MessageCallbacks
import com.metoly.metochat.feature.chat.impl.ui.component.MessageList
import com.metoly.metochat.feature.chat.impl.ui.component.MessageListPlaceholder
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ChatComposer
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ComposerActions
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.openFileWithDefaultApplication
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Shows the scroll-to-bottom button once the newest rows are this far out of view. */
private const val SCROLL_TO_BOTTOM_THRESHOLD = 3

/** Where the chat screen leads. */
@Immutable
internal class ChatNavigation(
    val onBack: () -> Unit,
    val onOpenMedia: (MediaViewerRoute) -> Unit,
    val onOpenLocation: (LocationViewerRoute) -> Unit,
    val onPickLocation: () -> Unit,
)

@Composable
internal fun ChatDestination(
    conversationId: String,
    navigation: ChatNavigation,
    viewModel: ChatViewModel = koinViewModel { parametersOf(conversationId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Read by the recording bar only (ten updates per second).
    val recording = viewModel.recording.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val playback = rememberVoicePlayback()
    val onAction: (ChatAction) -> Unit = remember(viewModel) { viewModel::onAction }
    val pickers = rememberAttachmentPickers { picked, asDocuments ->
        onAction(ChatAction.AttachFiles(picked.files, asDocuments, picked.unreadableCount))
    }
    val requestMicrophone = rememberPermissionRequest(AppPermission.Microphone) { granted ->
        onAction(if (granted) ChatAction.StartRecording else ChatAction.MicrophonePermissionDenied)
    }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is ChatEffect.PlayAudio -> playback.start(effect.key, effect.uri)
            is ChatEffect.AudioUnavailable -> {
                playback.cancelPreparing(effect.key)
                scope.launch { toastState.show(effect.error.message()) }
            }
            is ChatEffect.OpenFile -> if (!openWithDefaultApp(effect.path)) onAction(ChatAction.DocumentNotOpenable)
            else -> scope.launch { toastState.show(effect.message()) }
        }
    }
    LifecycleResumeEffect(viewModel) {
        onAction(ChatAction.VisibilityChanged(isVisible = true))
        onPauseOrDispose {
            playback.pause()
            onAction(ChatAction.VisibilityChanged(isVisible = false))
        }
    }

    ChatScreen(
        state = state,
        recording = { recording.value },
        toastState = toastState,
        playback = playback,
        pickers = pickers,
        requestMicrophone = requestMicrophone,
        onAction = onAction,
        navigation = navigation,
    )
}

/**
 * One conversation: live messages of every kind, typing indicator, read receipts, and the
 * composer with attachments and voice recording.
 */
@Composable
internal fun ChatScreen(
    state: ChatUiState,
    recording: () -> RecordingUi?,
    toastState: MetoToastState,
    playback: VoicePlayback,
    pickers: AttachmentPickers,
    requestMicrophone: () -> Unit,
    onAction: (ChatAction) -> Unit,
    navigation: ChatNavigation,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    composerState: TextFieldState = rememberTextFieldState(),
) {
    // Stable callbacks: created once per onAction (R-PERF-9), so list rows can skip.
    val onLoadOlder = remember(onAction) { { onAction(ChatAction.LoadOlderMessages) } }
    val onRetryLoadOlder = remember(onAction) { { onAction(ChatAction.RetryLoadOlderMessages) } }
    val callbacks = remember(onAction, navigation) {
        MessageCallbacks(
            onRetry = { clientId -> onAction(ChatAction.RetryMessage(clientId)) },
            onDelete = { clientId -> onAction(ChatAction.DeleteMessage(clientId)) },
            onOpenMedia = { items, index -> navigation.onOpenMedia(MediaViewerRoute(items, index)) },
            onOpenDocument = { key, source, fileName -> onAction(ChatAction.OpenDocument(key, source, fileName)) },
            onOpenLocation = { latitude, longitude, label ->
                navigation.onOpenLocation(LocationViewerRoute(latitude, longitude, label))
            },
            onPrepareAudio = { key, source -> onAction(ChatAction.PrepareAudio(key, source)) },
        )
    }
    val composerActions = remember(onAction, navigation, requestMicrophone, playback) {
        ComposerActions(
            onSend = { text -> onAction(ChatAction.SendMessage(text)) },
            onHasTextChanged = { hasText -> onAction(ChatAction.InputChanged(hasText)) },
            onRemoveAttachment = { key -> onAction(ChatAction.RemoveAttachment(key)) },
            onPickLocation = navigation.onPickLocation,
            onRecordRequested = {
                // Recording and playback never overlap.
                playback.pause()
                requestMicrophone()
            },
            onStopRecording = { send -> onAction(ChatAction.StopRecording(send)) },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            ChatTopBar(
                peer = state.peer,
                isPeerOnline = state.isPeerOnline,
                isPeerTyping = state.isPeerTyping,
                onBack = navigation.onBack,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            OfflineBanner(isOffline = state.isOffline)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.isUnavailable -> CenteredMessage(stringResource(Res.string.chat_unavailable))
                    state.isLoading -> MessageListPlaceholder()
                    else -> {
                        MessageList(
                            items = state.items,
                            isPeerTyping = state.isPeerTyping,
                            canLoadOlder = state.canLoadOlder,
                            loadOlderStatus = state.loadOlderStatus,
                            listState = listState,
                            onLoadOlder = onLoadOlder,
                            onRetryLoadOlder = onRetryLoadOlder,
                            callbacks = callbacks,
                            playback = playback,
                            openingDocumentKey = state.openingDocumentKey,
                        )
                        if (state.items.isEmpty() && !state.isPeerTyping) {
                            CenteredMessage(stringResource(Res.string.chat_empty))
                        }
                        ScrollToBottomButton(listState = listState, modifier = Modifier.align(Alignment.BottomEnd))
                    }
                }
                MetoToastHost(
                    state = toastState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(MetoSpacing.md),
                )
            }
            if (!state.isUnavailable) {
                ChatComposer(
                    state = composerState,
                    attachments = state.attachments,
                    canRecordVoice = state.canRecordVoice,
                    recording = recording,
                    pickers = pickers,
                    actions = composerActions,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ScrollToBottomButton(listState: LazyListState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    // Derived: recomposes only when visibility flips, not on every scroll pixel (R-PERF-6).
    val isVisible by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > SCROLL_TO_BOTTOM_THRESHOLD }
    }
    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier.padding(MetoSpacing.lg),
    ) {
        SmallFloatingActionButton(onClick = { scope.launch { listState.animateScrollToItem(0) } }) {
            Icon(
                painter = painterResource(MetoIcons.KeyboardArrowDown),
                contentDescription = stringResource(Res.string.chat_action_scroll_to_bottom),
            )
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(MetoSpacing.xl), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Opens a local file in the app the system picks; `false` when no app can open it. */
private fun openWithDefaultApp(path: String): Boolean = try {
    FileKit.openFileWithDefaultApplication(PlatformFile(path))
    true
} catch (e: Exception) {
    Logger.withTag("ChatScreen").w(e) { "No app opened the document" }
    false
}

private suspend fun ChatEffect.message(): String = when (this) {
    is ChatEffect.ShowMessageError -> messageErrorText(error)
    is ChatEffect.ShowConversationError -> when (error) {
        ConversationError.SessionExpired -> getString(Res.string.chat_error_session_expired)
        ConversationError.Network -> getString(Res.string.chat_error_network)
        ConversationError.NotFriends, ConversationError.Unknown -> getString(Res.string.chat_error_unknown)
    }
    is ChatEffect.ShowRecordingError -> when (error) {
        RecordingError.PermissionDenied -> getString(Res.string.chat_error_recording_permission)
        RecordingError.Unsupported -> getString(Res.string.chat_error_recording_unsupported)
        RecordingError.TooShort -> getString(Res.string.chat_error_recording_too_short)
        RecordingError.Failed -> getString(Res.string.chat_error_recording_failed)
    }
    is ChatEffect.ShowMediaError -> error.message()
    is ChatEffect.AudioUnavailable -> error.message()
    ChatEffect.ShowNoAppForDocument -> getString(Res.string.chat_error_no_app_for_file)
    // Handled by the screen, never shown as text.
    is ChatEffect.PlayAudio, is ChatEffect.OpenFile -> ""
}

private suspend fun MediaError.message(): String = when (this) {
    MediaError.NotFound -> getString(Res.string.chat_error_media_not_found)
    MediaError.SessionExpired -> getString(Res.string.chat_error_session_expired)
    MediaError.Network -> getString(Res.string.chat_error_network)
    MediaError.Unknown -> getString(Res.string.chat_error_unknown)
}
