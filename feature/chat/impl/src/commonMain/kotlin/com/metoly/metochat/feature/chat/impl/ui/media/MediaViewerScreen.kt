@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicatorDefaults
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSystemBarsOverride
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.designsystem.keyboard.rememberTapToDismissKeyboard
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.feature.chat.api.MediaViewerRoute
import com.metoly.metochat.feature.chat.impl.platform.canShareFiles
import com.metoly.metochat.feature.chat.impl.platform.shareFile
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_media_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_message_retry
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_back
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_show_controls
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_hide_controls
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_delete_album
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_save_access
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_save_failed
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_saved
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_share_failed
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MessageDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.messageErrorText
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun MediaViewerDestination(
    route: MediaViewerRoute,
    onClose: () -> Unit,
    viewModel: MediaViewerViewModel = koinViewModel { parametersOf(route.conversationId, route.clientId, route.position) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val currentOnClose by rememberUpdatedState(onClose)
    val currentState by rememberUpdatedState(state)
    val saveFileAs = rememberSaveFileAs(
        onSaved = { scope.launch { toastState.show(getString(Res.string.media_viewer_saved), MetoToastKind.Success) } },
        onFailed = { scope.launch { toastState.show(getString(Res.string.media_viewer_save_failed), MetoToastKind.Error) } },
    )

    // The page waiting for the permission that saving needs.
    var pendingSaveKey by rememberSaveable { mutableStateOf<String?>(null) }
    val requestSavePermission = rememberPermissionRequest(AppPermission.SaveMedia) { granted ->
        val key = pendingSaveKey ?: return@rememberPermissionRequest
        pendingSaveKey = null
        viewModel.onAction(if (granted) MediaViewerAction.Save(key) else MediaViewerAction.SaveAccessDenied)
    }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            MediaViewerEffect.ReplySent, MediaViewerEffect.Close -> currentOnClose()
            is MediaViewerEffect.SaveFileAs -> saveFileAs(effect.path, effect.fileName)
            is MediaViewerEffect.ShareFile -> scope.launch {
                try {
                    shareFile(effect.path)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("MediaViewer").w(e) { "The share sheet could not be shown" }
                    toastState.show(getString(Res.string.media_viewer_share_failed), MetoToastKind.Error)
                }
            }
            else -> scope.launch { toastState.show(effect.message(), effect.toastKind()) }
        }
    }

    // Always dark, like any photo viewer: photos look right and the chrome stays readable.
    MetoChatTheme(darkTheme = true) {
        MetoSystemBarsOverride(darkTheme = true)
        val actions = remember(viewModel, requestSavePermission) {
            MediaViewerActions(
                onAction = viewModel::onAction,
                onBack = { currentOnClose() },
                onSave = { key ->
                    val isSound = currentState.pages.firstOrNull { it.key == key }?.content is MediaContentUi.Audio
                    if (isSound) {
                        // Saved where the user chooses in the system dialog: no gallery permission.
                        viewModel.onAction(MediaViewerAction.Save(key))
                    } else {
                        pendingSaveKey = key
                        requestSavePermission()
                    }
                },
            )
        }
        MediaViewerScreen(state = state, actions = actions, toastState = toastState)
    }
}

/** What the viewer's controls do; one stable instance per screen (R-PERF-9). */
internal class MediaViewerActions(
    val onAction: (MediaViewerAction) -> Unit,
    val onBack: () -> Unit,
    /** Save page `key`; for photos and videos the screen asks for the permission first. */
    val onSave: (key: String) -> Unit,
)

/**
 * Full-screen photos, videos, voice messages and audio files of a conversation
 * (PROJECT_RULES §11.6). Newest on the left:
 * swiping to the right walks back in time, like the chat. A tap hides or shows the chrome: the
 * top bar (sender, date and time, back, the options menu) and the reply field.
 */
@Composable
internal fun MediaViewerScreen(
    state: MediaViewerUiState,
    actions: MediaViewerActions,
    toastState: MetoToastState,
    modifier: Modifier = Modifier,
) {
    // The pages only: the glass chrome and the toast above blur the photo without capturing themselves.
    val backdrop = rememberMetoBackdropState()
    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        when {
            state.initialError != null -> InitialMediaError(
                error = state.initialError,
                onRetry = { actions.onAction(MediaViewerAction.RetryOpening) },
                modifier = Modifier.align(Alignment.Center),
            )
            state.isLoading -> MetoLoadingIndicator(
                modifier = Modifier.align(Alignment.Center),
                colors = MetoLoadingIndicatorDefaults.colors(indicatorColor = Color.White),
            )
            else -> MediaPager(state = state, actions = actions, backdrop = backdrop)
        }
        // Back must remain available even if the first observation never succeeds.
        if (state.isLoading || state.initialError != null) {
            MetoGlassIconButton(
                onClick = actions.onBack,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(MetoSpacing.sm),
            ) {
                Icon(painterResource(MetoIcons.ArrowBack), contentDescription = stringResource(Res.string.media_viewer_back), tint = Color.White)
            }
        }
        // The pager is the toast's backdrop (R-COMP-43) once there is one; before, an opaque pill.
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop.takeUnless { state.isLoading || state.initialError != null }) {
            MetoToastHost(
                state = toastState,
                modifier = Modifier.align(Alignment.Center).padding(MetoSpacing.md),
            )
        }
    }
    state.deletion?.let { deletion ->
        MessageDeletionDialog(
            deletion = MessageDeletionUi(messageId = deletion.messageId, canDeleteForEveryone = deletion.canDeleteForEveryone),
            onDelete = { forEveryone -> actions.onAction(MediaViewerAction.ConfirmDeletion(forEveryone)) },
            onDismiss = { actions.onAction(MediaViewerAction.DismissDeletion) },
            isOffline = state.isOffline,
            note = if (deletion.albumSize > 1) stringResource(Res.string.media_viewer_delete_album, deletion.albumSize) else null,
        )
    }
}

@Composable
private fun InitialMediaError(error: MessageError, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val message by produceState(initialValue = "", key1 = error) { value = messageErrorText(error) }
    Column(modifier = modifier.padding(MetoSpacing.lg), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        Text(message, color = Color.White, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        MetoSecondaryButton(
            text = stringResource(Res.string.chat_message_retry),
            onClick = onRetry,
            modifier = Modifier.widthIn(max = MetoSpacing.messageMediaWidth),
        )
    }
}

@Composable
private fun MediaPager(state: MediaViewerUiState, actions: MediaViewerActions, backdrop: MetoBackdropState) {
    val pages by rememberUpdatedState(state.pages)
    // Created once the opened item is known (state.isLoading), so it starts right there.
    val pagerState = rememberPagerState(initialPage = state.startPage) { pages.size }
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    // Nothing behind the photo scrolls, so there is no drag to put the keyboard away with: a tap on
    // the photo does it while the keyboard is up, and toggles the chrome when it is not.
    val toggleChrome = rememberTapToDismissKeyboard { chromeVisible = !chromeVisible }
    val toggleChromeLabel = stringResource(
        if (chromeVisible) Res.string.media_viewer_hide_controls else Res.string.media_viewer_show_controls,
    )
    // View-only rotation per page, in quarter turns.
    val rotations = remember { mutableStateMapOf<String, Int>() }
    // Drafts belong to stable page keys, not to a pager index or an in-flight swipe.
    val replyDrafts = remember { mutableMapOf<String, TextFieldState>() }
    val settledKey = pages.getOrNull(pagerState.settledPage)?.key
    val replyState = remember(settledKey) { replyDrafts.getOrPut(settledKey.orEmpty()) { TextFieldState() } }
    var replyBarHeight by remember { mutableIntStateOf(0) }
    var topBarHeight by remember { mutableIntStateOf(0) }
    // The video the chrome gives controls to: the settled page, when it is a video.
    var activeVideo by remember { mutableStateOf<VideoPlayback?>(null) }
    val onVideoActiveChange = remember {
        { playback: VideoPlayback, isActive: Boolean ->
            activeVideo = if (isActive) playback else activeVideo.takeUnless { it === playback }
        }
    }
    SettledPageReporter(pagerState = pagerState, pages = { pages }, onAction = actions.onAction)

    val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val contentTopInset = if (chromeVisible && topBarHeight > 0) with(density) { topBarHeight.toDp() } else statusBarInset
    val contentBottomInset = if (replyBarHeight > 0) with(density) { replyBarHeight.toDp() } else navigationBarInset

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            // Black included, so letterboxed photos blur into black rather than nothing.
            modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop).background(Color.Black),
            // Newest first, laid out from the right: a swipe to the right shows older media.
            reverseLayout = true,
            // Neighbors are composed only when swiped to: videos and sound never load in the background.
            beyondViewportPageCount = 0,
            key = { index -> pages[index].key },
        ) { index ->
            val page = pages[index]
            when (val content = page.content) {
                is MediaContentUi.Photo -> ZoomablePhoto(
                    photo = content,
                    quarterTurns = rotations[page.key] ?: 0,
                    onTap = toggleChrome,
                    onTapLabel = toggleChromeLabel,
                    // The same key the bubble's tile carries: the photo the user tapped becomes
                    // the photo they are looking at, one element (P5).
                    sharedKey = page.key,
                )
                is MediaContentUi.Video -> VideoPage(
                    video = content,
                    isCurrent = { pagerState.settledPage == index },
                    quarterTurns = rotations[page.key] ?: 0,
                    onTap = toggleChrome,
                    onTapLabel = toggleChromeLabel,
                    onNeedPlayableUri = { actions.onAction(MediaViewerAction.ResolvePlayback(page.key)) },
                    onRetryPlayback = { actions.onAction(MediaViewerAction.ResolvePlayback(page.key, force = true)) },
                    onActiveChange = onVideoActiveChange,
                )
                is MediaContentUi.Audio -> AudioPage(
                    pageKey = page.key,
                    audio = content,
                    isCurrent = { pagerState.settledPage == index },
                    topInset = contentTopInset,
                    bottomInset = contentBottomInset,
                    onTap = toggleChrome,
                    onTapLabel = toggleChromeLabel,
                    onNeedPlayableUri = { actions.onAction(MediaViewerAction.ResolvePlayback(page.key)) },
                    onRetryPlayback = { actions.onAction(MediaViewerAction.ResolvePlayback(page.key, force = true)) },
                )
            }
        }

        val currentPage: () -> MediaPageUi? = remember(pagerState) { { pages.getOrNull(pagerState.settledPage) } }
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            MediaViewerChromeHost(
                state = state,
                chromeVisible = chromeVisible,
                currentPage = currentPage,
                replyState = replyState,
                actions = actions,
                onRotate = { key -> rotations[key] = (rotations[key] ?: 0) + 1 },
                onReplyBarHeightChanged = { replyBarHeight = it },
                onTopBarHeightChanged = { topBarHeight = it },
                activeVideo = activeVideo,
                videoInset = contentBottomInset,
            )
        }
    }
}

/** The glass top bar and reply field over the pager, shown and hidden with a tap. */
@Composable
private fun BoxScope.MediaViewerChromeHost(
    state: MediaViewerUiState,
    chromeVisible: Boolean,
    currentPage: () -> MediaPageUi?,
    replyState: TextFieldState,
    actions: MediaViewerActions,
    onRotate: (key: String) -> Unit,
    onReplyBarHeightChanged: (Int) -> Unit,
    onTopBarHeightChanged: (Int) -> Unit,
    activeVideo: VideoPlayback?,
    videoInset: Dp,
) {
    val motion = MaterialTheme.motionScheme
    VideoControlsHost(playback = activeVideo, chromeVisible = chromeVisible, videoInset = videoInset)
    AnimatedVisibility(
        visible = chromeVisible,
        enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { -it / 2 },
        exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { -it / 2 },
        modifier = Modifier.align(Alignment.TopCenter),
    ) {
        MediaViewerTopBar(
            page = currentPage,
            peerName = state.peerName,
            busyKeys = state.busyKeys,
            canShare = canShareFiles,
            onBack = actions.onBack,
            onSave = actions.onSave,
            onShare = { key -> actions.onAction(MediaViewerAction.Share(key)) },
            onRotate = onRotate,
            onDelete = { key -> actions.onAction(MediaViewerAction.Delete(key)) },
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .onSizeChanged { onTopBarHeightChanged(it.height) },
        )
    }

    ReplyBarHost(
        chromeVisible = chromeVisible,
        page = currentPage,
        replyState = replyState,
        onSend = { key, text -> actions.onAction(MediaViewerAction.SendReply(key, text)) },
        onHeightChanged = onReplyBarHeightChanged,
        modifier = Modifier.align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    )
}

/** The reply field, for pages that can still be replied to; reads the current page here, not in the pager. */
@Composable
private fun ReplyBarHost(
    chromeVisible: Boolean,
    page: () -> MediaPageUi?,
    replyState: TextFieldState,
    onSend: (key: String, text: String) -> Unit,
    onHeightChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = chromeVisible && page()?.canReply == true,
        enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 2 },
        exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { it / 2 },
        modifier = modifier,
    ) {
        DisposableEffect(Unit) { onDispose { onHeightChanged(0) } }
        MediaReplyBar(
            state = replyState,
            onSend = { text -> page()?.let { current -> onSend(current.key, text) } },
            modifier = Modifier.onSizeChanged { onHeightChanged(it.height) },
        )
    }
}

/** Tells the ViewModel where the pager rests. Reply drafts are kept by page key. */
@Composable
private fun SettledPageReporter(
    pagerState: PagerState,
    pages: () -> List<MediaPageUi>,
    onAction: (MediaViewerAction) -> Unit,
) {
    LaunchedEffect(pagerState) {
        snapshotFlow { pages().getOrNull(pagerState.settledPage)?.key }.collect { key ->
            if (key == null) return@collect
            onAction(MediaViewerAction.PageSettled(key))
        }
    }
}

private suspend fun MediaViewerEffect.message(): String = when (this) {
    MediaViewerEffect.Saved -> getString(Res.string.media_viewer_saved)
    is MediaViewerEffect.SaveFailed -> when (error) {
        MediaSaveError.Network -> getString(Res.string.chat_error_network)
        MediaSaveError.NotFound -> getString(Res.string.chat_error_media_not_found)
        MediaSaveError.Unknown -> getString(Res.string.media_viewer_save_failed)
    }
    MediaViewerEffect.SaveAccessDenied -> getString(Res.string.media_viewer_save_access)
    MediaViewerEffect.ShareFailed -> getString(Res.string.media_viewer_share_failed)
    is MediaViewerEffect.ShowMessageError -> messageErrorText(error)
    // Handled by the screen, never shown as text.
    is MediaViewerEffect.ShareFile, is MediaViewerEffect.SaveFileAs, MediaViewerEffect.ReplySent, MediaViewerEffect.Close -> ""
}

private fun MediaViewerEffect.toastKind(): MetoToastKind =
    if (this == MediaViewerEffect.Saved) MetoToastKind.Success else MetoToastKind.Error
