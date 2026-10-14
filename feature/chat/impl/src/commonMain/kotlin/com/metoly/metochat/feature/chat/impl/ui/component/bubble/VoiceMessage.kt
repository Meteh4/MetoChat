package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_download
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.VoiceWaveform
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.stringResource

private val VoiceWidth = MetoSpacing.messageMediaWidth - MetoSpacing.xxl
private val WaveformHeight = MetoSpacing.touchTarget

/**
 * A voice message with its control, live waveform and elapsed / total time. The control is a
 * download until the recording is on this device, a ring that fills while it arrives, and the play
 * button once it is there ([AudioControlButton]) — playback then runs from the copy on the device,
 * so a recording somebody sent can be heard with no connection at all. A recording of the user's
 * own ([isOwn]) plays straight away, as it always did.
 *
 * Only the bubble that plays redraws during playback; playback and seeking stop when [enabled] is
 * false.
 */
@Composable
internal fun VoiceMessage(
    messageKey: String,
    audio: MessageBodyUi.Audio,
    downloads: MediaDownloads,
    playback: AudioPlayback,
    isSending: Boolean,
    onDownload: () -> Unit,
    onPrepare: () -> Unit,
    isOwn: Boolean,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val isActive = playback.activeKey == messageKey
    val isPreparing = playback.preparingKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val colors = MaterialTheme.colorScheme
    val contentColor = LocalContentColor.current
    val motion = MaterialTheme.motionScheme

    Row(
        modifier = modifier
            .width(VoiceWidth)
            .mediaContentOutline(shape)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AudioControlButton(
            download = downloads.stateOf(audio.source),
            isPlaying = isPlaying,
            enabled = enabled,
            words = AudioControlWords(
                download = stringResource(Res.string.chat_voice_download),
                play = stringResource(Res.string.chat_voice_play),
                pause = stringResource(Res.string.chat_voice_pause),
            ),
            onDownload = onDownload,
            isOwn = isOwn,
            onPlay = { playback.toggle(messageKey, audio.durationMillis, onPrepare) },
            isBusy = isSending || isPreparing,
        )

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            VoiceWaveform(
                bars = audio.waveform,
                progress = { if (playback.activeKey == messageKey) playback.progress else 0f },
                playedColor = colors.primary,
                enabled = enabled && isActive,
                onSeek = { fraction -> playback.seek(messageKey, fraction) },
                modifier = Modifier.fillMaxWidth().height(WaveformHeight),
            )
            val total = MediaFormatter.duration(audio.durationMillis)
            val position = if (isActive) "${MediaFormatter.duration(playback.positionMillis)} / $total" else total
            AnimatedContent(
                targetState = position,
                transitionSpec = {
                    (
                        slideInVertically(motion.fastSpatialSpec()) { height -> height / 4 } +
                            fadeIn(motion.fastEffectsSpec())
                        ).togetherWith(
                        slideOutVertically(motion.fastSpatialSpec()) { height -> -height / 4 } +
                            fadeOut(motion.fastEffectsSpec()),
                    )
                },
                label = "voicePosition",
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
