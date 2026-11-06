@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_cancel_download
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_download
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioSeekBar
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val CardOutlineWidth = 1.dp
private val TrackIconSize = 14.dp
private const val ACTIVE_SURFACE_TINT = 0.12f
private const val ACTIVE_BORDER_ALPHA = 0.52f
private const val IDLE_BORDER_ALPHA = 0.3f
private const val BADGE_BG_ALPHA = 0.14f
private const val MAX_EXTENSION_LENGTH = 4

/**
 * An audio file attached to a message: a radial-lit play/download disc in [MetoAttachmentColors.Audio]
 * ([AudioControlButton]), a header row with audio track icon, file name and format badge, a liquid-glass
 * [AudioSeekBar] ([com.metoly.metochat.core.designsystem.component.MetoSlider], R-COMP-51) with live
 * scrub preview, and a tabular-nums time and file size footer.
 */
@Composable
internal fun AudioFileMessage(
    messageKey: String,
    audio: MessageBodyUi.AudioFile,
    downloads: MediaDownloads,
    playback: AudioPlayback,
    isSending: Boolean,
    uploadProgress: Float?,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onPrepare: () -> Unit,
    isOwn: Boolean,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val accentColor = MetoAttachmentColors.Audio
    val download = downloads.stateOf(audio.source)
    val isActive = playback.activeKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val isReady = isOwn || download is MediaDownloadUi.Downloaded
    var playWhenDownloaded by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(download, playWhenDownloaded) {
        if (playWhenDownloaded && download is MediaDownloadUi.Downloaded) {
            playWhenDownloaded = false
            playback.toggle(messageKey, audio.durationMillis ?: 0L, onPrepare)
        } else if (download is MediaDownloadUi.Failed) {
            playWhenDownloaded = false
        }
    }

    val isHighlighted = isPlaying || scrubFraction != null
    AudioCardSurface(shape = shape, isActive = isActive, isHighlighted = isHighlighted, modifier = modifier) {
        AudioControlButton(
            download = download,
            isPlaying = isPlaying,
            enabled = enabled,
            words = AudioControlWords(
                download = stringResource(Res.string.chat_audio_file_download),
                play = stringResource(Res.string.chat_audio_file_play),
                pause = stringResource(Res.string.chat_audio_file_pause),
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
            onPlay = { playback.toggle(messageKey, audio.durationMillis ?: 0L, onPrepare) },
            isOwn = isOwn,
            tint = accentColor,
            uploadProgress = uploadProgress,
            isBusy = playback.preparingKey == messageKey || (isSending && uploadProgress == null),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            AudioFileHeader(
                fileName = audio.fileName,
                badge = audioFormatBadgeLabel(audio.fileName, audio.file.mimeType),
            )
            AudioSeekBar(
                progress = if (isActive) playback.progress else 0f,
                activeColor = accentColor,
                inactiveColor = MaterialTheme.colorScheme.outline,
                enabled = enabled && isReady && !isSending,
                onScrub = { fraction -> scrubFraction = fraction },
                onSeek = { fraction ->
                    playback.seekOrStart(messageKey, fraction, audio.durationMillis ?: 0L, onPrepare)
                },
            )
            AudioFileFooter(audio, playback, isActive, isHighlighted, scrubFraction)
        }
    }
}

@Composable
private fun AudioCardSurface(
    shape: RoundedCornerShape,
    isActive: Boolean,
    isHighlighted: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val accentColor = MetoAttachmentColors.Audio
    val containerColor by animateColorAsState(
        targetValue = if (isHighlighted) {
            lerp(colors.surfaceContainerLow, accentColor, ACTIVE_SURFACE_TINT)
        } else {
            colors.surfaceContainerLow
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "audioFileContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isHighlighted || isActive) {
            accentColor.copy(alpha = ACTIVE_BORDER_ALPHA)
        } else {
            colors.outlineVariant.copy(alpha = IDLE_BORDER_ALPHA)
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "audioFileBorder",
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
private fun AudioFileHeader(fileName: String, badge: String?) {
    val accentColor = MetoAttachmentColors.Audio
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        Icon(
            painter = painterResource(MetoIcons.Audiotrack),
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(TrackIconSize),
        )
        Text(
            text = fileName,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
        if (badge != null) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = BADGE_BG_ALPHA))
                    .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs / 2),
            )
        }
    }
}

@Composable
private fun AudioFileFooter(
    audio: MessageBodyUi.AudioFile,
    playback: AudioPlayback,
    isActive: Boolean,
    isHighlighted: Boolean,
    scrubFraction: Float?,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val timeText = formatAudioFileTime(audio.durationMillis, playback, isActive, scrubFraction)
    val sizeText = audio.file.sizeBytes?.takeIf { it > 0L }?.let(MediaFormatter::fileSize)
        ?: audio.details.takeIf { it.isNotEmpty() }
    if (timeText == null && sizeText == null) return
    val timeColor by animateColorAsState(
        targetValue = if (isHighlighted) MetoAttachmentColors.Audio else colors.onSurfaceVariant,
        animationSpec = motion.fastEffectsSpec(),
        label = "audioFileFooterColor",
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = timeText ?: sizeText.orEmpty(),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = if (timeText != null) timeColor else colors.onSurfaceVariant,
        )
        if (timeText != null && sizeText != null) {
            Text(text = sizeText, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}

private fun formatAudioFileTime(
    durationMillis: Long?,
    playback: AudioPlayback,
    isActive: Boolean,
    scrubFraction: Float?,
): String? {
    val totalMillis = if (isActive && playback.activeDurationMillis > 0L) {
        playback.activeDurationMillis
    } else {
        durationMillis?.takeIf { it > 0L }
    }
    return when {
        scrubFraction != null && totalMillis != null -> {
            val targetMillis = (totalMillis * scrubFraction.coerceIn(0f, 1f)).toLong()
            "${MediaFormatter.duration(targetMillis)} / ${MediaFormatter.duration(totalMillis)}"
        }
        isActive && totalMillis != null -> {
            "${MediaFormatter.duration(playback.positionMillis)} / ${MediaFormatter.duration(totalMillis)}"
        }
        isActive -> MediaFormatter.duration(playback.positionMillis)
        totalMillis != null -> MediaFormatter.duration(totalMillis)
        else -> null
    }
}

internal fun audioFormatBadgeLabel(fileName: String, mimeType: String?): String? {
    val ext = fileName.substringAfterLast('.', missingDelimiterValue = "")
        .trim()
        .uppercase()
        .takeIf { it.length in 2..MAX_EXTENSION_LENGTH && it.all(Char::isLetterOrDigit) }
    if (ext != null) return ext
    val subType = mimeType
        ?.substringAfter('/', missingDelimiterValue = "")
        ?.substringBefore(';')
        ?.removePrefix("x-")
        ?.trim()
        ?.uppercase()
    return when (subType) {
        "MPEG" -> "MP3"
        "MP4", "MP4A-LATM" -> "M4A"
        "VORBIS", "OGG" -> "OGG"
        "WAV", "WAVE", "VND.WAVE" -> "WAV"
        "FLAC", "AAC", "OPUS" -> subType
        else -> subType?.takeIf { it.length in 2..MAX_EXTENSION_LENGTH && it.all(Char::isLetterOrDigit) }
    }
}
