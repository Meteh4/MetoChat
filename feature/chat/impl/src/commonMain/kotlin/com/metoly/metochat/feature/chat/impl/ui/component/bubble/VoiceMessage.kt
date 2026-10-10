package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.VoiceWaveform
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val VoiceWidth = MetoSpacing.messageMediaWidth - MetoSpacing.xxl
private val WaveformHeight = MetoSpacing.touchTarget
private val ButtonSize = MetoSpacing.touchTarget
private val ProgressStroke = MetoSpacing.xxs

/**
 * A voice message: play / pause, its waveform (filling as it plays; tap to jump) and its length
 * (the position while playing). Only the bubble that plays redraws during playback.
 */
@Composable
internal fun VoiceMessage(
    messageKey: String,
    audio: MessageBodyUi.Audio,
    playback: AudioPlayback,
    isSending: Boolean,
    onPrepare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isActive = playback.activeKey == messageKey
    val isPreparing = playback.preparingKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val color = LocalContentColor.current

    Row(
        modifier = modifier.width(VoiceWidth).padding(end = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(ButtonSize), contentAlignment = Alignment.Center) {
            if (isPreparing || isSending) {
                CircularProgressIndicator(color = color, strokeWidth = ProgressStroke, modifier = Modifier.size(ButtonSize / 2))
            } else {
                IconButton(onClick = { playback.toggle(messageKey, audio.durationMillis, onPrepare) }) {
                    Icon(
                        painter = painterResource(if (isPlaying) MetoIcons.Pause else MetoIcons.PlayArrow),
                        contentDescription = stringResource(
                            if (isPlaying) Res.string.chat_voice_pause else Res.string.chat_voice_play,
                        ),
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            VoiceWaveform(
                bars = audio.waveform,
                progress = { if (playback.activeKey == messageKey) playback.progress else 0f },
                playedColor = color,
                enabled = isActive,
                onSeek = { fraction -> playback.seek(messageKey, fraction) },
                modifier = Modifier.fillMaxWidth().height(WaveformHeight),
            )
            Text(
                text = MediaFormatter.duration(if (isActive) playback.positionMillis else audio.durationMillis),
                style = MaterialTheme.typography.labelSmall,
                color = color.copy(alpha = SECONDARY_CONTENT_ALPHA),
            )
        }
    }
}
