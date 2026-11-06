@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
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
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.feature.chat.api.MediaViewerRoute
import com.metoly.metochat.feature.chat.impl.platform.canShareFiles
import com.metoly.metochat.feature.chat.impl.platform.shareFile
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_media_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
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
        MediaViewerScreen(state = state, actions = actions, toastState = toastState, downloads = viewModel.downloads)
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
    downloads: MediaDownloads,
    modifier: Modifier = Modifier,
) {
    // The pages only: the glass chrome and the toast above blur the photo without capturing themselves.
    val backdrop = rememberMetoBackdropState()
    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        if (state.isLoading) {
            // The viewer is black by design in both themes, so the indicator is lit in white
            // rather than in the theme primary, which would not carry on it.
            MetoLoadingIndicator(
                modifier = Modifier.align(Alignment.Center),
                colors = MetoLoadingIndicatorDefaults.colors(indicatorColor = Color.White),
            )
        } else {
            MediaPager(state = state, actions = actions, backdrop = backdrop, downloads = downloads)
        }
        // The pager is the toast's backdrop (R-COMP-43) once there is one; before, an opaque pill.
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop.takeUnless { state.isLoading }) {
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
private fun MediaPager(
    state: MediaViewerUiState,
    actions: MediaViewerActions,
    backdrop: MetoBackdropState,
    downloads: MediaDownloads,
) {
    val pages by rememberUpdatedState(state.pages)
    // Created once the opened item is known (state.isLoading), so it starts right there.
    val pagerState = rememberPagerState(initialPage = state.startPage) { pages.size }
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    val toggleChrome = remember { { chromeVisible = !chromeVisible } }
    // View-only rotation per page, in quarter turns; saved, so a viewer the system recreated (or a
    // device turned by the user, on Android) keeps the rotation the user gave its photos.
    val rotations = rememberSaveable(saver = RotationsSaver) { mutableStateMapOf<String, Int>() }
    val replyState = rememberTextFieldState()
    var replyBarHeight by remember { mutableIntStateOf(0) }
    var topBarHeight by remember { mutableIntStateOf(0) }
    // The video the chrome gives controls to: the settled page, when it is a video.
    var activeVideo by remember { mutableStateOf<VideoPlayback?>(null) }
    val onVideoActiveChange = remember {
        { playback: VideoPlayback, isActive: Boolean ->
            activeVideo = if (isActive) playback else activeVideo.takeUnless { it === playback }
        }
    }
    SettledPageReporter(pagerState = pagerState, pages = { pages }, replyState = replyState, onAction = actions.onAction)

    val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val contentTopInset = if (chromeVisible && topBarHeight > 0) with(density) { topBarHeight.toDp() } else statusBarInset
    val contentBottomInset = if (replyBarHeight > 0) with(density) { replyBarHeight.toDp() } else navigationBarInset
    // What a photo or a video fits into: the window minus the system bars. Media whose shape is
    // close to the screen's — a screenshot, a screen recording, a portrait video — would otherwise
    // be fitted to the whole window, with its top edge under the status bar and its bottom edge
    // under the home indicator, so the viewer opens looking zoomed in and the media is never seen
    // whole (ADR 0062). The chrome is deliberately not subtracted: it floats over the media, so
    // tapping it away must not resize it, and the keyboard is not either, for the same reason.
    val mediaInsets = WindowInsets.systemBars.only(WindowInsetsSides.Vertical)

    // Swipe down to leave, the way a phone's photo viewer closes: the page follows the finger and
    // the viewer closes past a short distance or with a flick (iOS has no edge-swipe back here,
    // and the pager already owns horizontal drags).
    val pull = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()
    var dragAllowed by remember { mutableStateOf(true) }
    var pageHeight by remember { mutableIntStateOf(0) }
    val dismissDistance = with(density) { DISMISS_DISTANCE.toPx() }
    val dismissVelocity = with(density) { DISMISS_VELOCITY.toPx() }
    // The reply field keeps its own gestures: a drag that starts inside it never closes the viewer.
    val replyBarTop = (pageHeight - replyBarHeight).toFloat()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { pageHeight = it.height }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    if (dragAllowed) dragScope.launch { pull.snapTo((pull.value + delta).coerceAtLeast(0f)) }
                },
                onDragStarted = { start ->
                    dragAllowed = !(chromeVisible && replyBarHeight > 0 && start.y > replyBarTop)
                },
                onDragStopped = { velocity ->
                    val leaves = dragAllowed && (pull.value >= dismissDistance || velocity >= dismissVelocity)
                    if (leaves) actions.onBack() else pull.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                },
            )
            .graphicsLayer {
                translationY = pull.value
                val progress = (pull.value / dismissDistance).coerceIn(0f, 1f)
                val scale = 1f - DISMISS_SCALE_DROP * progress
                scaleX = scale
                scaleY = scale
                alpha = 1f - DISMISS_ALPHA_DROP * progress
            },
    ) {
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
            Box(modifier = Modifier.fillMaxSize()) {
                when (val content = page.content) {
                    // The copy on this device when there is one: a photo the app has downloaded must
                    // not be fetched from Storage again, which is what opened black on a device that
                    // was holding the file (ADR 0063).
                    is MediaContentUi.Photo -> ZoomablePhoto(
                        photo = content.copy(source = downloads.displayed(content.source)),
                        quarterTurns = rotations[page.key] ?: 0,
                        onTap = toggleChrome,
                        modifier = Modifier.windowInsetsPadding(mediaInsets),
                        // The same key the bubble's tile carries: the photo the user tapped becomes
                        // the photo they are looking at, one element (P5).
                        sharedKey = page.key,
                        position = index + 1,
                        positionCount = pages.size,
                    )
                    is MediaContentUi.Video -> VideoPage(
                        video = content.copy(thumbnail = content.thumbnail?.let(downloads::displayed)),
                        isCurrent = { pagerState.settledPage == index },
                        quarterTurns = rotations[page.key] ?: 0,
                        onTap = toggleChrome,
                        onNeedPlayableUri = { actions.onAction(MediaViewerAction.ResolvePlayback(page.key)) },
                        onActiveChange = onVideoActiveChange,
                        modifier = Modifier.windowInsetsPadding(mediaInsets),
                        position = index + 1,
                        positionCount = pages.size,
                    )
                    is MediaContentUi.Audio -> AudioPage(
                        pageKey = page.key,
                        audio = content,
                        isCurrent = { pagerState.settledPage == index },
                        topInset = contentTopInset,
                        bottomInset = contentBottomInset,
                        onTap = toggleChrome,
                        onNeedPlayableUri = { actions.onAction(MediaViewerAction.ResolvePlayback(page.key)) },
                        position = index + 1,
                        positionCount = pages.size,
                    )
                }
                // The media is fitted inside the system bars, so a tap on the strips above and
                // below it reached nothing and the chrome could not be toggled there. These
                // answer taps only: drags pass through to the pager and the zoom.
                PageTapStrip(alignment = Alignment.TopCenter, height = statusBarInset, onClick = toggleChrome)
                PageTapStrip(alignment = Alignment.BottomCenter, height = navigationBarInset, onClick = toggleChrome)
            }
        }

        val currentPage: () -> MediaPageUi? = remember(pagerState) { { pages.getOrNull(pagerState.currentPage) } }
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

/** Tells the ViewModel where the pager rests; a reply draft belongs to its photo, so it is cleared on leaving. */
@Composable
private fun SettledPageReporter(
    pagerState: PagerState,
    pages: () -> List<MediaPageUi>,
    replyState: TextFieldState,
    onAction: (MediaViewerAction) -> Unit,
) {
    LaunchedEffect(pagerState) {
        var previousKey: String? = null
        snapshotFlow { pages().getOrNull(pagerState.settledPage)?.key }.collect { key ->
            if (key == null) return@collect
            if (previousKey != null && previousKey != key) replyState.clearText()
            previousKey = key
            onAction(MediaViewerAction.PageSettled(key))
        }
    }
}

/**
 * A strip that answers a tap with [onClick] and lets every drag through: the space above and below
 * the media, where the system bars are, has no media to tap.
 */
@Composable
private fun BoxScope.PageTapStrip(alignment: Alignment, height: Dp, onClick: () -> Unit) {
    if (height <= 0.dp) return
    Box(
        modifier = Modifier
            .align(alignment)
            .fillMaxWidth()
            .height(height)
            .pointerInput(onClick) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    // A drag (a swipe to the next page, a pan of a zoomed photo) cancels the tap.
                    if (waitForUpOrCancellation() != null) onClick()
                }
            },
    )
}

/** How far a page travels before the viewer closes on release. */
private val DISMISS_DISTANCE = 96.dp

/** The flick that closes the viewer however short the travel was. */
private val DISMISS_VELOCITY = 1200.dp

/** How much the page shrinks and fades on the way out, at [DISMISS_DISTANCE]. */
private const val DISMISS_SCALE_DROP = 0.12f
private const val DISMISS_ALPHA_DROP = 0.4f

/**
 * Keeps the per-page rotation across a saved viewer state (a restored process, a turned device).
 * The saved value is a flat list of `key, turns` pairs ([flattenRotations]), which is what a
 * platform's saved state can hold — see the note there for why the map could not be.
 */
private val RotationsSaver: Saver<SnapshotStateMap<String, Int>, Any> = Saver(
    save = { rotations -> flattenRotations(rotations) },
    restore = { saved -> mutableStateMapOf<String, Int>().apply { putAll(rotationsFromSaved(saved)) } },
)

/**
 * The quarter turns as a flat list of `key, turns` pairs — what the saved state can hold.
 *
 * Not the state map itself, and not `SnapshotStateMap.toMap()` either: that returns the immutable
 * map Compose keeps *inside* the state, which is neither `Serializable` nor `Parcelable`, and it is
 * empty (and prints as `{}`) the moment the viewer opens. Android's registry refused it, so opening
 * any photo or video crashed with `{} cannot be saved using the current SaveableStateRegistry`;
 * iOS has no such registry check, which is why only Android showed it. A list of strings and ints
 * is what a `Bundle` takes, and [rotationsFromSaved] puts it back together.
 */
internal fun flattenRotations(rotations: Map<String, Int>): List<Any> =
    rotations.flatMap { (key, turns) -> listOf(key, turns) }

/** Reads what [flattenRotations] wrote, ignoring anything that no longer looks like a pair. */
internal fun rotationsFromSaved(saved: Any?): Map<String, Int> {
    if (saved !is List<*>) return emptyMap()
    val rotations = LinkedHashMap<String, Int>(saved.size / 2)
    var index = 0
    while (index + 1 < saved.size) {
        val key = saved[index]
        val turns = saved[index + 1]
        if (key is String && turns is Int) rotations[key] = turns
        index += 2
    }
    return rotations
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
