@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_cancel_download
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_download
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.VoiceWaveform
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val CardOutlineWidth = 1.dp
private val MicIconSize = 13.dp
private val UnplayedDotSize = 6.dp
private const val ACTIVE_SURFACE_TINT = 0.14f
private const val ACTIVE_BORDER_ALPHA = 0.52f
private const val IDLE_BORDER_ALPHA = 0.3f

/**
 * A voice message inside a bubble: a radial-lit play/download disc ([AudioControlButton]), an
 * interactive scrubbable [VoiceWaveform] with live timestamp preview, and a metadata footer with
 * microphone badge, tabular duration readout, and an unplayed indicator dot for incoming recordings.
 */
@Composable
internal fun VoiceMessage(
    messageKey: String,
    audio: MessageBodyUi.Audio,
    downloads: MediaDownloads,
    playback: AudioPlayback,
    isSending: Boolean,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onPrepare: () -> Unit,
    isOwn: Boolean,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    uploadProgress: Float? = null,
    enabled: Boolean = true,
) {
    val download = downloads.stateOf(audio.source)
    val isActive = playback.activeKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val isReady = isOwn || download is MediaDownloadUi.Downloaded
    val isUnplayed = !isOwn && !isActive && !playback.hasBeenPlayed(messageKey)
    var playWhenDownloaded by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(download, playWhenDownloaded) {
        if (playWhenDownloaded && download is MediaDownloadUi.Downloaded) {
            playWhenDownloaded = false
            playback.toggle(messageKey, audio.durationMillis, onPrepare)
        } else if (download is MediaDownloadUi.Failed) {
            playWhenDownloaded = false
        }
    }

    val isHighlighted = isPlaying || scrubFraction != null
    VoiceCardSurface(shape = shape, isActive = isActive, isHighlighted = isHighlighted, modifier = modifier) {
        AudioControlButton(
            download = download,
            isPlaying = isPlaying,
            enabled = enabled,
            words = AudioControlWords(
                download = stringResource(Res.string.chat_voice_download),
                play = stringResource(Res.string.chat_voice_play),
                pause = stringResource(Res.string.chat_voice_pause),
                cancel = stringResource(Res.string.chat_media_cancel_download),
            ),
            onDownload = {
                playWhenDownloaded = true
                onDownload()
            },
            // A download the user no longer wants is stopped by tapping the turning disc, and the
            // play it was waiting for is dropped with it (ADR 0065 §4).
            onCancel = {
                playWhenDownloaded = false
                onCancelDownload()
            },
            onPlay = { playback.toggle(messageKey, audio.durationMillis, onPrepare) },
            isOwn = isOwn,
            uploadProgress = uploadProgress,
            isBusy = playback.preparingKey == messageKey || (isSending && uploadProgress == null),
        )
        Column(modifier = Modifier.weight(1f)) {
            VoiceWaveform(
                waveform = audio.waveform,
                progress = if (isActive) playback.progress else 0f,
                activeColor = MaterialTheme.colorScheme.primary,
                inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                enabled = enabled && isReady && !isSending,
                isPlaying = isPlaying,
                onScrub = { fraction -> scrubFraction = fraction },
                onSeek = { fraction -> playback.seekOrStart(messageKey, fraction, audio.durationMillis, onPrepare) },
            )
            Spacer(modifier = Modifier.height(MetoSpacing.xxs))
            VoiceMessageFooter(
                audio = audio,
                download = download,
                playback = playback,
                isActive = isActive,
                isHighlighted = isHighlighted,
                isOwn = isOwn,
                isUnplayed = isUnplayed,
                scrubFraction = scrubFraction,
            )
        }
    }
}

@Composable
private fun VoiceCardSurface(
    shape: RoundedCornerShape,
    isActive: Boolean,
    isHighlighted: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val containerColor by animateColorAsState(
        targetValue = if (isHighlighted) {
            lerp(colors.surfaceContainerLow, colors.primaryContainer, ACTIVE_SURFACE_TINT)
        } else {
            colors.surfaceContainerLow
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "voiceCardContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isHighlighted || isActive) {
            colors.primary.copy(alpha = ACTIVE_BORDER_ALPHA)
        } else {
            colors.outlineVariant.copy(alpha = IDLE_BORDER_ALPHA)
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "voiceCardBorder",
    )
    Surface(
        shape = shape,
        color = containerColor,
        contentColor = colors.onSurface,
        modifier = modifier.width(MediaBubbleWidth).border(CardOutlineWidth, borderColor, shape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            content = content,
        )
    }
}

@Composable
private fun VoiceMessageFooter(
    audio: MessageBodyUi.Audio,
    download: MediaDownloadUi,
    playback: AudioPlayback,
    isActive: Boolean,
    isHighlighted: Boolean,
    isOwn: Boolean,
    isUnplayed: Boolean,
    scrubFraction: Float?,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val timeText = formatVoiceTime(audio.durationMillis, playback, isActive, scrubFraction)
    val metaColor by animateColorAsState(
        targetValue = if (isHighlighted) colors.primary else colors.onSurfaceVariant,
        animationSpec = motion.fastEffectsSpec(),
        label = "voiceFooterColor",
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        ) {
            Icon(
                painter = painterResource(MetoIcons.Mic),
                contentDescription = null,
                tint = if (isHighlighted || isUnplayed) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(MicIconSize),
            )
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = metaColor,
            )
            AnimatedVisibility(
                visible = isUnplayed,
                enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
            ) {
                Box(
                    modifier = Modifier
                        .padding(start = MetoSpacing.xxs)
                        .size(UnplayedDotSize)
                        .clip(CircleShape)
                        .background(colors.primary),
                )
            }
        }
        val sizeBytes = audio.file.sizeBytes
        if (!isOwn && download !is MediaDownloadUi.Downloaded && sizeBytes != null && sizeBytes > 0L) {
            Text(
                text = MediaFormatter.fileSize(sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

private fun formatVoiceTime(
    durationMillis: Long,
    playback: AudioPlayback,
    isActive: Boolean,
    scrubFraction: Float?,
): String {
    val totalMillis = if (isActive && playback.activeDurationMillis > 0L) {
        playback.activeDurationMillis
    } else {
        durationMillis
    }
    return when {
        scrubFraction != null && totalMillis > 0L -> {
            val targetMillis = (totalMillis * scrubFraction.coerceIn(0f, 1f)).toLong()
            "${MediaFormatter.duration(targetMillis)} / ${MediaFormatter.duration(totalMillis)}"
        }
        isActive && totalMillis > 0L -> {
            "${MediaFormatter.duration(playback.positionMillis)} / ${MediaFormatter.duration(totalMillis)}"
        }
        isActive -> MediaFormatter.duration(playback.positionMillis)
        else -> MediaFormatter.duration(totalMillis)
    }
}
