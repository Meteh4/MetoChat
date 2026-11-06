@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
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
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_video_progress
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_backward
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_forward
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val PlayButtonSize = 56.dp

/**
 * The video controls in the glass chrome above the pager, shown with the chrome: play / pause
 * and a seek bar, floating above [videoInset]. The chrome is outside the pager, so the glass
 * blurs the video behind it. [playback] is the settled video page's; `null` hides the controls.
 * Seeking is live ([VideoPlayback]): the video follows the finger along the bar and plays on when
 * it lifts.
 */
@Composable
internal fun BoxScope.VideoControlsHost(playback: VideoPlayback?, chromeVisible: Boolean, videoInset: Dp) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = playback != null && chromeVisible,
        enter = fadeIn(motion.defaultEffectsSpec()),
        exit = fadeOut(motion.fastEffectsSpec()),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        playback?.let { VideoControls(playback = it, bottomInset = videoInset) }
    }
}

@Composable
private fun VideoControls(playback: VideoPlayback, bottomInset: Dp) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottomInset)
            .padding(horizontal = MetoSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        PlayPauseButton(playing = playback.isPlaying, onToggle = playback::togglePlayback)
        SeekBar(playback)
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
private fun SeekBar(playback: VideoPlayback) {
    MetoGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Column(modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm)) {
            // Within the playback window, which is the whole video unless a trim is previewed.
            val positionLabel = stringResource(Res.string.media_viewer_video_progress)
            val backwardLabel = stringResource(Res.string.chat_audio_seek_backward)
            val forwardLabel = stringResource(Res.string.chat_audio_seek_forward)
            val seekEnabled = playback.shownDurationMillis > 0L
            MetoSlider(
                value = playback.shownFraction,
                enabled = seekEnabled,
                modifier = Modifier.semantics {
                    contentDescription = positionLabel
                    if (seekEnabled) {
                        customActions = listOf(
                            CustomAccessibilityAction(backwardLabel) {
                                playback.scrubShown((playback.shownFraction - 0.1f).coerceIn(0f, 1f))
                                playback.finish()
                                true
                            },
                            CustomAccessibilityAction(forwardLabel) {
                                playback.scrubShown((playback.shownFraction + 0.1f).coerceIn(0f, 1f))
                                playback.finish()
                                true
                            },
                        )
                    }
                },
                onValueChange = playback::scrubShown,
                onValueChangeFinished = playback::finish,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val style = MaterialTheme.typography.labelMedium
                Text(text = MediaFormatter.duration(playback.shownPositionMillis), style = style)
                Text(text = MediaFormatter.duration(playback.shownDurationMillis), style = style)
            }
        }
    }
}
