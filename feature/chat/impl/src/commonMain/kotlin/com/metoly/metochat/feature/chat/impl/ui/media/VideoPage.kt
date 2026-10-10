package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.platform.playableUri
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_video
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_pause
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_play
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_video_error
import io.github.kdroidfilter.composemediaplayer.InitialPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerSurface
import io.github.kdroidfilter.composemediaplayer.rememberVideoPlayerState
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val PlayButtonSize = 64.dp
private const val SLIDER_MAX = 1000f
private const val CONTROLS_ALPHA = 0.5f

/**
 * A video page: plays while it is the settled page and pauses when swiped away. Tapping toggles
 * the viewer's chrome, and with it the controls (play / pause and a seek bar above
 * [bottomInset]). [quarterTurns] rotates it for viewing, like photos.
 */
@Composable
internal fun VideoPage(
    video: MediaContentUi.Video,
    isCurrent: () -> Boolean,
    controlsVisible: Boolean,
    quarterTurns: Int,
    bottomInset: Dp,
    onTap: () -> Unit,
    onNeedPlayableUri: () -> Unit,
) {
    val player = rememberVideoPlayerState()
    var opened by remember { mutableStateOf(false) }
    var viewport by remember { mutableStateOf(Size.Zero) }
    val rotation by animateFloatAsState(
        targetValue = quarterTurns * QUARTER_TURN_DEGREES,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "videoRotation",
    )
    val currentOnNeedPlayableUri by rememberUpdatedState(onNeedPlayableUri)

    // The streaming URL is fetched only for videos the user actually looks at.
    LaunchedEffect(video.playableUri, video.isUnavailable) {
        if (video.playableUri == null && !video.isUnavailable) currentOnNeedPlayableUri()
    }
    LaunchedEffect(player, video.playableUri) {
        val uri = video.playableUri ?: return@LaunchedEffect
        snapshotFlow { isCurrent() }.collect { current ->
            when {
                current && !opened -> {
                    player.openUri(playableUri(uri), InitialPlayerState.PLAY)
                    opened = true
                }
                current -> player.play()
                else -> player.pause()
            }
        }
    }

    // Never plays on in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it.toSize() }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationZ = rotation
                    val scale = sidewaysScale(viewport, Size(player.aspectRatio, 1f), rotation)
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            VideoPlayerSurface(playerState = player, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            // The poster frame until the first video frame is ready.
            if (!opened || (player.isLoading && !player.isPlaying)) {
                video.thumbnail?.let { thumbnail ->
                    AsyncImage(
                        model = thumbnail,
                        contentDescription = stringResource(Res.string.chat_media_video),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        when {
            video.isUnavailable || player.error != null -> Text(
                text = stringResource(Res.string.media_viewer_video_error),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier.background(Color.Black.copy(alpha = CONTROLS_ALPHA), MaterialTheme.shapes.small)
                    .padding(MetoSpacing.md),
            )
            video.playableUri == null || player.isLoading -> CircularProgressIndicator(color = Color.White)
            else -> AnimatedVisibility(visible = controlsVisible, enter = fadeIn(), exit = fadeOut()) {
                PlayPauseButton(player)
            }
        }
        AnimatedVisibility(
            visible = controlsVisible && opened && player.error == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            SeekBar(player = player, bottomInset = bottomInset)
        }
    }
}

@Composable
private fun PlayPauseButton(player: VideoPlayerState) {
    FilledIconButton(
        onClick = { if (player.isPlaying) player.pause() else player.play() },
        modifier = Modifier.size(PlayButtonSize),
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = CONTROLS_ALPHA)),
    ) {
        Icon(
            painter = painterResource(if (player.isPlaying) MetoIcons.Pause else MetoIcons.PlayArrow),
            contentDescription = stringResource(if (player.isPlaying) Res.string.media_viewer_pause else Res.string.media_viewer_play),
            tint = Color.White,
        )
    }
}

@Composable
private fun SeekBar(player: VideoPlayerState, bottomInset: Dp) {
    // A glass panel floating above the bottom inset.
    MetoGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottomInset)
            .padding(horizontal = MetoSpacing.md),
    ) {
        Column(modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm)) {
            Slider(
                value = player.sliderPos,
                onValueChange = { player.seekStart(it) },
                onValueChangeFinished = { player.seekFinished() },
                valueRange = 0f..SLIDER_MAX,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = player.positionText, style = MaterialTheme.typography.labelMedium, color = Color.White)
                Text(text = player.durationText, style = MaterialTheme.typography.labelMedium, color = Color.White)
            }
        }
    }
}
