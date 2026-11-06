@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoIconDiscDefaults
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_media_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_audio
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_audio_error
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_pause
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_play
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_retry
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_voice
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioSeekBar
import com.metoly.metochat.feature.chat.impl.ui.audio.VoiceWaveform
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.AudioControlButton
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.AudioControlWords
import org.jetbrains.compose.resources.stringResource

/**
 * Player presentation only: no native player, URL resolution or lifecycle ownership. Layout uses
 * the page's available space (after chrome), not platform orientation, so split windows work too.
 */
@Composable
internal fun AudioPageContent(
    pageKey: String,
    audio: MediaContentUi.Audio,
    isPlaying: Boolean,
    isPreparing: Boolean,
    progress: () -> Float,
    positionMillis: () -> Long,
    durationMillis: () -> Long?,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** Asks for the streaming URL again: what a page whose fetch failed offers. */
    onRetry: () -> Unit = {},
) {
    val accent = if (audio.isVoice) MaterialTheme.colorScheme.primary else MetoAttachmentColors.Audio
    val breath = rememberPageBreath(active = isPlaying)
    val artworkLight = {
        val base = if (isPlaying) MetoIconDiscDefaults.PRESSED_LIGHT else MetoIconDiscDefaults.IDLE_LIGHT
        base * breath()
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val wide = useWideAudioLayout(maxWidth.value, maxHeight.value, LocalDensity.current.fontScale)
        val compact = maxHeight < CompactHeight
        val artworkSize = if (wide || compact) CompactArtworkSize else ArtworkSize
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(vertical = MetoSpacing.lg),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (wide) {
                Row(
                    modifier = Modifier.widthIn(max = WidePlayerMaxWidth).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AudioIdentity(audio, accent, artworkSize, artworkLight, Modifier.weight(1f))
                    AudioTransport(pageKey, audio, isPlaying, isPreparing, progress, positionMillis,
                        durationMillis, accent, onTogglePlay, onSeek, Modifier.weight(1.4f), onRetry)
                }
            } else {
                Column(
                    modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) MetoSpacing.lg else MetoSpacing.xxl),
                ) {
                    AudioIdentity(audio, accent, artworkSize, artworkLight)
                    AudioTransport(pageKey, audio, isPlaying, isPreparing, progress, positionMillis,
                        durationMillis, accent, onTogglePlay, onSeek, onRetry = onRetry)
                }
            }
        }
    }
}

@Composable
private fun AudioIdentity(
    audio: MediaContentUi.Audio,
    accent: Color,
    artworkSize: Dp,
    lightIntensity: () -> Float,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        MetoIconDisc(
            icon = if (audio.isVoice) MetoIcons.Mic else MetoIcons.Audiotrack,
            tint = accent,
            size = artworkSize,
            lightIntensity = lightIntensity,
        )
        Text(
            text = audio.fileName?.takeIf { it.isNotBlank() } ?: stringResource(
                if (audio.isVoice) Res.string.media_viewer_voice else Res.string.media_viewer_audio,
            ),
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
        if (audio.details.isNotBlank()) {
            Text(
                text = audio.details,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = SECONDARY_ALPHA),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Fast-changing progress stays below the artwork/title, rather than recomposing the whole page. */
@Composable
private fun AudioTransport(
    pageKey: String,
    audio: MediaContentUi.Audio,
    isPlaying: Boolean,
    isPreparing: Boolean,
    progress: () -> Float,
    positionMillis: () -> Long,
    durationMillis: () -> Long?,
    accent: Color,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    var scrubFraction by remember(pageKey) { mutableStateOf<Float?>(null) }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        AudioPageSeekControl(
            audio = audio, progress = progress(), accentColor = accent,
            enabled = !audio.isUnavailable && !isPreparing, isPlaying = isPlaying,
            onScrub = { scrubFraction = it }, onSeek = onSeek,
        )
        PlaybackTimes(positionMillis, durationMillis, scrubFraction)
        Spacer(Modifier.height(MetoSpacing.lg))
        if (audio.isUnavailable) {
            // The message is also the retry: a page that could not fetch its URL is asked again by
            // tapping it, rather than staying unusable for as long as the viewer is open.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onRetry)
                    .padding(MetoSpacing.sm)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(
                    text = when (audio.failure) {
                        MediaPlaybackFailure.Network -> stringResource(Res.string.chat_error_network)
                        MediaPlaybackFailure.NotFound -> stringResource(Res.string.chat_error_media_not_found)
                        MediaPlaybackFailure.Unknown, null -> stringResource(Res.string.media_viewer_audio_error)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(Res.string.media_viewer_retry),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = SECONDARY_ALPHA),
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            val playLabel = stringResource(Res.string.media_viewer_play)
            AudioControlButton(
                download = MediaDownloadUi.Downloaded(localPath = ""),
                isPlaying = isPlaying, enabled = !isPreparing,
                words = AudioControlWords(playLabel, playLabel, stringResource(Res.string.media_viewer_pause)),
                onDownload = onTogglePlay, onPlay = onTogglePlay,
                isOwn = true, tint = accent, size = PlayButtonSize, isBusy = isPreparing,
            )
        }
    }
}

@Composable
private fun AudioPageSeekControl(
    audio: MediaContentUi.Audio,
    progress: Float,
    accentColor: Color,
    enabled: Boolean,
    isPlaying: Boolean,
    onScrub: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
) {
    if (audio.waveform.isNotEmpty()) {
        VoiceWaveform(
            waveform = audio.waveform,
            progress = progress,
            activeColor = accentColor,
            inactiveColor = Color.White.copy(alpha = WaveformTrackAlpha),
            enabled = enabled,
            isPlaying = isPlaying,
            onScrub = onScrub,
            onSeek = onSeek,
            modifier = Modifier.fillMaxWidth().height(WaveformHeight),
        )
    } else {
        AudioSeekBar(
            progress = progress,
            activeColor = accentColor,
            inactiveColor = Color.White.copy(alpha = SeekTrackAlpha),
            enabled = enabled,
            onScrub = onScrub,
            onSeek = onSeek,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun rememberPageBreath(active: Boolean): () -> Float {
    if (!active) return { 1f }
    val transition = rememberInfiniteTransition(label = "audioPageBreath")
    val breath = transition.animateFloat(
        initialValue = BREATH_MIN_LIGHT,
        targetValue = 1f,
        // Continuous decorative breathing is the R-MOT-1 exception; read in the disc draw phase.
        animationSpec = infiniteRepeatable(tween(BREATH_DURATION_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "audioPageBreathFactor",
    )
    return { breath.value }
}

/** Position and length; only this row recomposes while playing or scrubbing. */
@Composable
private fun PlaybackTimes(
    positionMillis: () -> Long,
    durationMillis: () -> Long?,
    scrubFraction: Float?,
) {
    val duration = durationMillis()
    val position = when {
        scrubFraction != null && duration != null && duration > 0L -> (duration * scrubFraction.coerceIn(0f, 1f)).toLong()
        else -> positionMillis()
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text = MediaFormatter.duration(position),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = Color.White,
        )
        Text(
            text = duration?.let(MediaFormatter::duration).orEmpty(),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = Color.White,
        )
    }
}

// Page-only geometry; shared spacing and controls keep their design-system tokens.
private val ArtworkSize = 160.dp
private val CompactArtworkSize = 96.dp
private val CompactHeight = 420.dp
private val WidePlayerMaxWidth = 880.dp
private val PlayButtonSize = 72.dp
private val WaveformHeight = 56.dp
private const val SECONDARY_ALPHA = 0.7f
private const val WaveformTrackAlpha = 0.3f
private const val SeekTrackAlpha = 0.65f
private const val BREATH_DURATION_MILLIS = 1_600
private const val BREATH_MIN_LIGHT = 0.72f
