@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.keepawake.KeepScreenOnEffect
import com.metoly.metochat.feature.chat.impl.platform.VideoCanvas
import com.metoly.metochat.feature.chat.impl.platform.playableUri
import com.metoly.metochat.feature.chat.impl.platform.startVideoSound
import com.metoly.metochat.feature.chat.impl.platform.stopVideoSound
import com.metoly.metochat.feature.chat.impl.platform.videoZoomContentSize
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_media_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_media_video
import com.metoly.metochat.feature.chat.impl.resources.chat_media_video_with_position
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_retry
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
 * rotates it, like photos. The poster frame covers the player only until the video has first
 * played, and stands in for it behind the player always: the platform player draws outside the
 * composition, so it is the poster the glass chrome's blur source captures (see [VideoPoster]).
 * A seek (especially a live scrub's seeks, every hundred milliseconds) loads briefly and
 * must never flash the poster or the spinner over the frame being chosen. The media editor
 * previews a trim through [window] and a mute through [muted] (ADR 0028). [modifier] sizes the
 * page, so the viewer can fit the video inside the area the system bars leave visible (ADR 0062).
 */
@Composable
internal fun VideoPage(
    video: MediaContentUi.Video,
    isCurrent: () -> Boolean,
    quarterTurns: Int,
    onTap: () -> Unit,
    onNeedPlayableUri: () -> Unit,
    onActiveChange: (playback: VideoPlayback, isActive: Boolean) -> Unit,
    window: PlaybackWindow? = null,
    muted: Boolean = false,
    modifier: Modifier = Modifier,
    /** This page's place in the viewer (1-based) and how many pages it has; `0` outside a pager. */
    position: Int = 0,
    positionCount: Int = 0,
) {
    val player = rememberVideoPlayerState()
    val playback = rememberVideoPlayback(player)
    SideEffect { playback.window = window }
    LaunchedEffect(player, muted) { player.volume = if (muted) 0f else 1f }
    var hasPlayed by remember { mutableStateOf(false) }
    var viewport by remember { mutableStateOf(Size.Zero) }
    // The video's own size: its box for the zoom bounds, and the size the rotation fits.
    val contentSize = videoZoomContentSize(player)
    val zoomState = rememberMediaZoom(contentSize, quarterTurns)
    val rotation by animateFloatAsState(
        targetValue = quarterTurns * QUARTER_TURN_DEGREES,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "videoRotation",
    )
    val currentOnNeedPlayableUri by rememberUpdatedState(onNeedPlayableUri)
    val currentOnActiveChange by rememberUpdatedState(onActiveChange)

    // The streaming URL is fetched only for videos the user actually looks at.
    LaunchedEffect(video.playableUri, video.isUnavailable) {
        if (video.playableUri == null && !video.isUnavailable) currentOnNeedPlayableUri()
    }
    LaunchedEffect(playback) {
        snapshotFlow { isCurrent() }.collect { current -> currentOnActiveChange(playback, current) }
    }
    LaunchedEffect(player) {
        snapshotFlow { player.isPlaying }.first { it }
        hasPlayed = true
    }
    DisposableEffect(playback) {
        onDispose { currentOnActiveChange(playback, false) }
    }
    // A video that failed to open stays failed until it is asked again: a tap on its pill (or a
    // fresh streaming URL, which changes [MediaContentUi.Video.playableUri]) bumps this, and
    // [PlayWhileCurrent] opens it once more without the viewer having to be closed.
    var openRequests by remember(playback) { mutableStateOf(0) }
    PlayWhileCurrent(
        playback = playback,
        streamUri = video.playableUri,
        openRequests = openRequests,
        isCurrent = isCurrent,
    )
    val description = if (positionCount > 0) {
        stringResource(Res.string.chat_media_video_with_position, position, positionCount)
    } else {
        stringResource(Res.string.chat_media_video)
    }
    // The screen must not lock in the middle of the video, and the sound must behave like a video
    // player's ([VideoSound]): both end when the video pauses or the page leaves.
    KeepScreenOnEffect(enabled = player.isPlaying)
    VideoSound(playback)

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxSize()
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
                // The blur stand-in: what the composition draws where the player's frames are.
                VideoPoster(video, description = null)
                VideoCanvas(playerState = player, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                // The poster frame until the video first plays; never again over a seek.
                if (!hasPlayed) VideoPoster(video, description = description)
            }
        }
        VideoStatus(
            video = video,
            player = player,
            onRetry = currentOnNeedPlayableUri,
            onReopen = { openRequests++ },
        )
    }
}

/**
 * Opens the video the first time the page is current and plays it. It plays on when the page is
 * current again (an ended video from its start, through [VideoPlayback.play]) and pauses when it
 * is swiped away or the app goes to the background.
 *
 * A **new [streamUri]** (`null` → a URL, or one URL → a refetched one) and a bumped
 * [openRequests] both mean "open again": the marker starts over and the player is given the URL
 * a second time. A player error on its own is *not* one of those — reopening by itself would be a
 * loop against a file that will never play — only the user's tap is.
 */
@Composable
private fun PlayWhileCurrent(
    playback: VideoPlayback,
    streamUri: String?,
    openRequests: Int,
    isCurrent: () -> Boolean,
) {
    var opened by remember(playback) { mutableStateOf(false) }
    LaunchedEffect(playback, streamUri, openRequests) {
        val uri = streamUri ?: return@LaunchedEffect
        // Reaching here at all means something asked for an open: the first URL, a refetched one,
        // or the retry pill. The marker does not, so a failure of that open is not retried silently.
        opened = false
        snapshotFlow { isCurrent() }.collect { current ->
            when {
                current && !opened -> {
                    playback.player.openUri(playableUri(uri), InitialPlayerState.PLAY)
                    opened = true
                }
                current -> playback.play()
                else -> playback.pause()
            }
        }
    }
    // Never plays on in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playback.pause() }
}

/**
 * The platform's audio setup while the video plays. iOS needs one: without a playback category a
 * video's sound is silenced by the Ring/Silent switch, and an interruption is not reported. The
 * session is given back the moment the video pauses, so music the video interrupted can resume.
 */
@Composable
private fun VideoSound(playback: VideoPlayback) {
    val playing = playback.player.isPlaying
    DisposableEffect(playing, playback) {
        if (playing) startVideoSound(onInterruption = playback::pause) else stopVideoSound()
        onDispose { stopVideoSound() }
    }
}

/**
 * The video's still frame as Compose content. Drawn over the player until the video first plays,
 * and — always, with no [description] — behind it as the pre-first-frame fill: the iOS canvas draws the
 * video's frames into the composition (`AVPlayerItemVideoOutput`) and is transparent until the
 * first one lands, so the still is what shows — and what the glass chrome's backdrop has to
 * blur — while the video loads. Without a thumbnail there is nothing to draw and the blur sees
 * black, as before.
 */
@Composable
private fun VideoPoster(video: MediaContentUi.Video, description: String?) {
    val thumbnail = video.thumbnail ?: return
    AsyncImage(
        model = thumbnail,
        contentDescription = description,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * What stands over the video: an error, or a spinner once loading has lasted
 * ([rememberDelayedLoading]). An error that came from fetching the streaming URL says why and is
 * **tappable**: asking again is the retry, and the page goes back to its spinner. An error the
 * player itself reported (a codec, a file the decoder will not take) is tappable too: [onReopen]
 * gives the player the URL again, so one bad moment is not the end of the video.
 */
@Composable
private fun VideoStatus(
    video: MediaContentUi.Video,
    player: VideoPlayerState,
    onRetry: () -> Unit,
    onReopen: () -> Unit,
) {
    val showsLoading = rememberDelayedLoading(player)
    val failure = video.failure
    when {
        video.isUnavailable -> StatusPill(
            message = when (failure) {
                MediaPlaybackFailure.Network -> stringResource(Res.string.chat_error_network)
                MediaPlaybackFailure.NotFound -> stringResource(Res.string.chat_error_media_not_found)
                MediaPlaybackFailure.Unknown, null -> stringResource(Res.string.media_viewer_video_error)
            },
            hint = stringResource(Res.string.media_viewer_retry),
            onClick = onRetry,
        )
        player.error != null -> StatusPill(
            message = stringResource(Res.string.media_viewer_video_error),
            hint = stringResource(Res.string.media_viewer_retry),
            onClick = onReopen,
        )
        video.playableUri == null || showsLoading -> CircularProgressIndicator(color = Color.White)
    }
}

/** A message over the video, in the viewer's glass-on-black style; [onClick] makes it a retry. */
@Composable
private fun StatusPill(message: String, hint: String? = null, onClick: (() -> Unit)? = null) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .background(Color.Black.copy(alpha = CONTROLS_ALPHA), MaterialTheme.shapes.small)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(MetoSpacing.md)
            // A screen reader is told the page failed, and that it can be asked again.
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(text = message, style = MaterialTheme.typography.bodyLarge, color = Color.White)
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = CONTROLS_ALPHA + CONTROLS_ALPHA),
            )
        }
    }
}

/**
 * Whether [player] has been loading for [LOADING_INDICATOR_DELAY_MS] or more: a stall worth a
 * spinner, as opposed to the moment a seek takes.
 */
@Composable
private fun rememberDelayedLoading(player: VideoPlayerState): Boolean {
    val loading = player.isLoading
    var delayed by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) delay(LOADING_INDICATOR_DELAY_MS.milliseconds)
        delayed = loading
    }
    return delayed
}
