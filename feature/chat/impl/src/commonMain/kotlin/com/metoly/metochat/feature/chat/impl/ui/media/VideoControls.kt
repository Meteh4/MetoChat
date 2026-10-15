package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoSlider
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_pause
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_play
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val PlayButtonSize = 56.dp
private const val SLIDER_MAX = 1000f

/**
 * The video controls in the glass chrome above the pager, shown with the chrome: play / pause
 * and a seek bar, floating above [videoInset]. The chrome is outside the pager, so the glass
 * blurs the video behind it. [player] is the settled video page; `null` hides the controls.
 */
@Composable
internal fun BoxScope.VideoControlsHost(player: VideoPlayerState?, chromeVisible: Boolean, videoInset: Dp) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = player != null && chromeVisible,
        enter = fadeIn(motion.defaultEffectsSpec()),
        exit = fadeOut(motion.fastEffectsSpec()),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        player?.let { VideoControls(player = it, bottomInset = videoInset) }
    }
}

@Composable
private fun VideoControls(player: VideoPlayerState, bottomInset: Dp) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottomInset)
            .padding(horizontal = MetoSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        PlayPauseButton(player)
        SeekBar(player)
    }
}

@Composable
private fun PlayPauseButton(player: VideoPlayerState) {
    MetoGlassIconButton(
        onClick = { if (player.isPlaying) player.pause() else player.play() },
        modifier = Modifier.size(PlayButtonSize),
        tint = MetoGlassDefaults.chromeTint,
    ) {
        Icon(
            painter = painterResource(if (player.isPlaying) MetoIcons.Pause else MetoIcons.PlayArrow),
            contentDescription = stringResource(if (player.isPlaying) Res.string.media_viewer_pause else Res.string.media_viewer_play),
        )
    }
}

@Composable
private fun SeekBar(player: VideoPlayerState) {
    MetoGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Column(modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm)) {
            MetoSlider(
                value = player.sliderPos,
                onValueChange = { player.seekStart(it) },
                onValueChangeFinished = { player.seekFinished() },
                valueRange = 0f..SLIDER_MAX,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = player.positionText, style = MaterialTheme.typography.labelMedium)
                Text(text = player.durationText, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
