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
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_pause
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_play
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val PlayButtonSize = 56.dp

/**
 * The video controls in the glass chrome above the pager, shown with the chrome: play / pause
 * and a seek bar, floating above [videoInset]. The chrome is outside the pager, so the glass
 * blurs the video behind it. [player] is the settled video page; `null` hides the controls.
 * Seeking is live ([VideoScrub]): the video follows the finger along the bar and plays on when it
 * lifts.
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
    val scrub = rememberVideoScrub(player)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottomInset)
            .padding(horizontal = MetoSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        // A video paused for a scrub still reads as playing: it plays on when the finger lifts.
        PlayPauseButton(playing = player.isPlaying || scrub.resumesOnRelease, onToggle = scrub::togglePlayback)
        SeekBar(player, scrub)
    }
}

@Composable
private fun PlayPauseButton(playing: Boolean, onToggle: () -> Unit) {
    MetoGlassIconButton(
        onClick = onToggle,
        modifier = Modifier.size(PlayButtonSize),
        tint = MetoGlassDefaults.chromeTint,
    ) {
        val label = if (playing) Res.string.media_viewer_pause else Res.string.media_viewer_play
        Icon(
            painter = painterResource(if (playing) MetoIcons.Pause else MetoIcons.PlayArrow),
            contentDescription = stringResource(label),
        )
    }
}

/** The seek bar with the position and the length under it, in the app's own `m:ss` (as the audio page). */
@Composable
private fun SeekBar(player: VideoPlayerState, scrub: VideoScrub) {
    MetoGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Column(modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm)) {
            MetoSlider(
                value = player.sliderPos,
                onValueChange = scrub::scrubTo,
                onValueChangeFinished = scrub::finish,
                valueRange = 0f..SEEK_BAR_END,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = MediaFormatter.duration(scrub.positionMillis), style = MaterialTheme.typography.labelMedium)
                Text(text = MediaFormatter.duration(scrub.durationMillis), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
