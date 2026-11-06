@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.platform.KeepScreenAwake
import com.metoly.metochat.feature.chat.impl.platform.VideoCanvas
import com.metoly.metochat.feature.chat.impl.platform.playableUri
import com.metoly.metochat.feature.chat.impl.platform.videoZoomContentSize
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_video
import com.metoly.metochat.feature.chat.impl.resources.chat_message_retry
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_video_error
import io.github.kdroidfilter.composemediaplayer.InitialPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import io.github.kdroidfilter.composemediaplayer.rememberVideoPlayerState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.milliseconds
import me.saket.telephoto.zoomable.zoomable
import org.jetbrains.compose.resources.stringResource

private const val CONTROLS_ALPHA = 0.5f

/** How long the player must be loading before the spinner shows: a seek's flicker never does. */
private const val LOADING_INDICATOR_DELAY_MS = 400L

/**
 * A video page: plays while it is the settled page and pauses when swiped away. Tapping toggles
 * the viewer's chrome, and the video zooms like a photo ([rememberMediaZoom], R-VIEW-3): pinch,
 * double tap, one-finger zoom, flings, mouse wheel. The controls are not drawn here: the page
 * reports its [VideoPlayback] through [onActiveChange] while it is current, and the chrome above
 * the pager shows them, so the glass blurs the video instead of blurring itself. [quarterTurns]
 * rotates it, like photos. The poster is shown until the player's first frame is ready. On iOS
 * this is the actual frame arriving in the Compose canvas, not merely playback starting.
 * A seek (especially a live scrub's seeks, every hundred milliseconds) loads briefly and
 * must never flash the poster or the spinner over the frame being chosen. The media editor
 * previews a trim through [window] and a mute through [muted] (ADR 0028).
 */
@Composable
internal fun VideoPage(
    video: MediaContentUi.Video,
    isCurrent: () -> Boolean,
    quarterTurns: Int,
    onTap: () -> Unit,
    onTapLabel: String? = null,
    onNeedPlayableUri: () -> Unit,
    onActiveChange: (playback: VideoPlayback, isActive: Boolean) -> Unit,
    onRetryPlayback: (() -> Unit)? = null,
    window: PlaybackWindow? = null,
    muted: Boolean = false,
) {
    val player = rememberVideoPlayerState()
    val playback = rememberVideoPlayback(player)
    SideEffect { playback.window = window }
    LaunchedEffect(player, muted) { player.volume = if (muted) 0f else 1f }
    var viewport by remember { mutableStateOf(Size.Zero) }
    var localRetry by remember(player) { mutableStateOf(0L) }
    val frameKey = VideoFrameSessionKey(video.playableUri, video.playbackRevision, localRetry)
    val frameSession = remember(player, frameKey) { VideoFrameSession() }
    // The video's own size: its box for the zoom bounds, and the size the rotation fits.
    val contentSize = frameSession.size ?: videoZoomContentSize(player)
    val zoomState = rememberMediaZoom(contentSize, quarterTurns, contentAlreadyFitted = true)
    val rotation by animateFloatAsState(
        targetValue = quarterTurns * QUARTER_TURN_DEGREES,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "videoRotation",
    )
    val currentOnNeedPlayableUri by rememberUpdatedState(onNeedPlayableUri)
    val currentIsCurrent by rememberUpdatedState(isCurrent)
    val currentOnActiveChange by rememberUpdatedState(onActiveChange)

    // The streaming URL is fetched only for videos the user actually looks at.
    LaunchedEffect(video.playableUri, video.isUnavailable) {
        if (video.playableUri == null && !video.isUnavailable) {
            snapshotFlow { currentIsCurrent() }.first { it }
            currentOnNeedPlayableUri()
        }
    }
    LaunchedEffect(playback) {
        snapshotFlow { currentIsCurrent() }.collect { current -> currentOnActiveChange(playback, current) }
    }
    DisposableEffect(playback) {
        onDispose { currentOnActiveChange(playback, false) }
    }
    val foreground = PlayWhileCurrent(
        playback, streamUri = video.playableUri, revision = video.playbackRevision,
        localRetry = localRetry, isCurrent = { currentIsCurrent() },
    )
    KeepScreenAwake(foreground && currentIsCurrent() && player.isPlaying && player.error == null)

    val videoLabel = stringResource(Res.string.chat_media_video)
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics(mergeDescendants = true) {
                    contentDescription = videoLabel
                    if (onTapLabel != null) onClick(label = onTapLabel) { onTap(); true }
                }
                .onSizeChanged { viewport = it.toSize() }
                .zoomable(state = zoomState, onClick = { onTap() }),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationZ = rotation
                        val scale = sidewaysScale(viewport, contentSize, rotation)
                        scaleX = scale
                        scaleY = scale
                    },
            ) {
                // Only one poster: once a frame is available it must not show through the
                // letterbox around the video. A seek keeps the last frame rather than flashing it.
                key(player, frameKey) {
                    VideoCanvas(
                        playerState = player,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        onFrameState = frameSession::report,
                    )
                }
                if (!frameSession.hasFrame) VideoPoster(video)
            }
        }
        VideoStatus(video, player, frameSession.hasFrame, onRetry = {
            if (video.isUnavailable) {
                currentOnNeedPlayableUri()
            } else {
                playback.pause()
                player.clearError()
                frameSession.reset()
                if (onRetryPlayback != null) onRetryPlayback() else localRetry++
            }
        })
    }
}

/**
 * Opens the video the first time the page is current and plays it. It plays on when the page is
 * current again (an ended video from its start, through [VideoPlayback.play]) and pauses when it
 * is swiped away or the app goes to the background.
 */
@Composable
private fun PlayWhileCurrent(
    playback: VideoPlayback,
    streamUri: String?,
    revision: Long,
    localRetry: Long,
    isCurrent: () -> Boolean,
): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentIsCurrent by rememberUpdatedState(isCurrent)
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var opened by remember(playback) { mutableStateOf<Triple<String, Long, Long>?>(null) }
    var wasCurrent by remember(playback) { mutableStateOf(false) }
    var resumeAfterPause by remember(playback) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        resumeAfterPause = playback.isPlaying
        foreground = false
        playback.pause()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { foreground = true }
    LaunchedEffect(playback, streamUri, revision, localRetry) {
        val uri = streamUri
        if (uri == null) {
            playback.pause()
            opened = null
            return@LaunchedEffect
        }
        snapshotFlow { currentIsCurrent() to foreground }.collect { (current, active) ->
            when {
                !active || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> playback.pause()
                !current -> {
                    playback.pause()
                    wasCurrent = false
                    resumeAfterPause = false
                }
                opened != Triple(uri, revision, localRetry) -> {
                    playback.player.clearError()
                    playback.player.openUri(playableUri(uri), InitialPlayerState.PLAY)
                    opened = Triple(uri, revision, localRetry)
                    wasCurrent = true
                    resumeAfterPause = false
                }
                !wasCurrent || resumeAfterPause -> {
                    playback.play()
                    wasCurrent = true
                    resumeAfterPause = false
                }
            }
        }
    }
    return foreground
}

/** The still frame shown while the first video frame is being prepared. */
@Composable
private fun VideoPoster(video: MediaContentUi.Video) {
    val thumbnail = video.thumbnail ?: return
    AsyncImage(
        model = thumbnail,
        contentDescription = null, // The video surface supplies the accessible label.
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
    )
}

/** What stands over the video: an error, or a spinner once loading has lasted ([rememberDelayedLoading]). */
@Composable
private fun VideoStatus(video: MediaContentUi.Video, player: VideoPlayerState, hasFrame: Boolean, onRetry: () -> Unit) {
    val showsLoading = rememberDelayedLoading(player.isLoading || (video.playableUri != null && !hasFrame))
    when {
        video.isUnavailable || player.error != null -> Column(
            modifier = Modifier.background(Color.Black.copy(alpha = CONTROLS_ALPHA), MaterialTheme.shapes.small)
                .padding(MetoSpacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(Res.string.media_viewer_video_error), style = MaterialTheme.typography.bodyLarge, color = Color.White)
            MetoSecondaryButton(
                text = stringResource(Res.string.chat_message_retry),
                onClick = onRetry,
                modifier = Modifier.widthIn(max = MetoSpacing.messageMediaWidth),
            )
        }
        video.playableUri == null || showsLoading -> CircularProgressIndicator(color = Color.White)
    }
}

/**
 * Whether loading has lasted [LOADING_INDICATOR_DELAY_MS] or more: a stall worth a spinner,
 * as opposed to the moment a seek takes.
 */
@Composable
private fun rememberDelayedLoading(loading: Boolean): Boolean {
    var delayed by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) delay(LOADING_INDICATOR_DELAY_MS.milliseconds)
        delayed = loading
    }
    return delayed
}
