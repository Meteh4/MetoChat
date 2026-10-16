package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoIconDiscDefaults
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.MediaFormatter
import com.metoly.metochat.feature.chat.impl.model.MediaItemUi
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_audio_error
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_pause
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_play
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_voice
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioSeekBar
import com.metoly.metochat.feature.chat.impl.ui.audio.VoiceWaveform
import com.metoly.metochat.feature.chat.impl.ui.audio.rememberAudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.AudioControlButton
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.AudioControlWords
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val ArtworkSize = 144.dp
private val PlayButtonSize = 64.dp
private val MaxBarWidth = 340.dp
private const val BREATH_DURATION_MILLIS = 1_600
private const val BREATH_MIN_LIGHT = 0.72f

/**
 * Full-screen audio or voice page in the media viewer: a radial-lit [MetoIconDisc] artwork,
 * title, interactive [VoiceWaveform] or [AudioSeekBar] ([com.metoly.metochat.core.designsystem.component.MetoSlider]),
 * live timestamp readout, and a tactile radial-lit play/pause disc ([AudioControlButton]).
 */
@Composable
internal fun AudioPage(
    audio: MediaItemUi.Audio,
    isCurrentPage: Boolean,
    isActive: Boolean,
    resolveUrl: suspend () -> String?,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playback = rememberAudioPlayback()
    val pageKey = remember(audio) { "${audio.messageId}_${audio.indexInMessage}" }
    val currentAudio by rememberUpdatedState(audio)
    val currentResolveUrl by rememberUpdatedState(resolveUrl)
    val scope = rememberCoroutineScope()
    var hasFailed by remember(audio) { mutableStateOf(false) }

    val startPlayback: () -> Unit = {
        hasFailed = false
        scope.launch {
            val url = currentResolveUrl()
            if (url != null) {
                playback.start(pageKey, url)
            } else {
                playback.cancelPreparing(pageKey)
                hasFailed = true
            }
        }
    }

    LaunchedEffect(isCurrentPage, isActive) {
        if (isCurrentPage && isActive) {
            if (playback.activeKey == null && playback.preparingKey == null) {
                playback.toggle(pageKey, currentAudio.durationMillis ?: 0L, onPrepare = startPlayback)
            }
        } else {
            playback.pause()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onTap = { onToggleChrome() }) },
        contentAlignment = Alignment.Center,
    ) {
        AudioPageContent(
            audio = audio,
            pageKey = pageKey,
            playback = playback,
            hasFailed = hasFailed,
            onTogglePlay = {
                playback.toggle(pageKey, currentAudio.durationMillis ?: 0L, onPrepare = startPlayback)
            },
            onSeek = { fraction ->
                playback.seekOrStart(pageKey, fraction, currentAudio.durationMillis ?: 0L, onPrepare = startPlayback)
            },
        )
    }
}

@Composable
private fun AudioPageContent(
    audio: MediaItemUi.Audio,
    pageKey: String,
    playback: AudioPlayback,
    hasFailed: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    val isThisActive = playback.activeKey == pageKey
    val isPreparing = playback.preparingKey == pageKey
    val isPlaying = isThisActive && playback.isPlaying
    val progress = if (isThisActive) playback.progress else 0f
    val accentColor = if (audio.isVoice) MaterialTheme.colorScheme.primary else MetoAttachmentColors.Audio
    val artworkBreath = rememberPageBreath(active = isPlaying)
    var scrubFraction by remember(audio) { mutableStateOf<Float?>(null) }

    Column(
        modifier = Modifier
            .widthIn(max = MaxBarWidth)
            .fillMaxWidth()
            .padding(horizontal = MetoSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MetoIconDisc(
            icon = if (audio.isVoice) MetoIcons.Mic else MetoIcons.Audiotrack,
            tint = accentColor,
            size = ArtworkSize,
            lightIntensity = {
                val base = if (isPlaying) MetoIconDiscDefaults.PressedLight else MetoIconDiscDefaults.IdleLight
                base * artworkBreath()
            },
        )
        Spacer(modifier = Modifier.height(MetoSpacing.lg))
        Text(
            text = audio.fileName ?: stringResource(Res.string.media_viewer_voice),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(MetoSpacing.xl))
        AudioPageSeekControl(
            audio = audio,
            progress = progress,
            accentColor = accentColor,
            enabled = !isPreparing,
            isPlaying = isPlaying,
            onScrub = { fraction -> scrubFraction = fraction },
            onSeek = onSeek,
        )
        Spacer(modifier = Modifier.height(MetoSpacing.xs))
        PlaybackTimes(
            playback = playback,
            pageKey = pageKey,
            durationMillis = audio.durationMillis,
            scrubFraction = scrubFraction,
        )
        Spacer(modifier = Modifier.height(MetoSpacing.lg))
        if (hasFailed) {
            Text(
                text = stringResource(Res.string.media_viewer_audio_error),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(MetoSpacing.md))
        }
        val playLabel = stringResource(Res.string.media_viewer_play)
        val pauseLabel = stringResource(Res.string.media_viewer_pause)
        AudioControlButton(
            download = MediaDownloadUi.Downloaded(path = ""),
            isPlaying = isPlaying,
            enabled = !isPreparing,
            words = AudioControlWords(download = playLabel, play = playLabel, pause = pauseLabel),
            onDownload = onTogglePlay,
            onPlay = onTogglePlay,
            isOwn = true,
            tint = accentColor,
            size = PlayButtonSize,
            isBusy = isPreparing,
        )
    }
}

@Composable
private fun AudioPageSeekControl(
    audio: MediaItemUi.Audio,
    progress: Float,
    accentColor: Color,
    enabled: Boolean,
    isPlaying: Boolean,
    onScrub: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
) {
    if (audio.isVoice && audio.waveform.isNotEmpty()) {
        VoiceWaveform(
            waveform = audio.waveform,
            progress = progress,
            activeColor = accentColor,
            inactiveColor = Color.White.copy(alpha = 0.3f),
            enabled = enabled,
            isPlaying = isPlaying,
            onScrub = onScrub,
            onSeek = onSeek,
        )
    } else {
        AudioSeekBar(
            progress = progress,
            activeColor = accentColor,
            inactiveColor = Color.White.copy(alpha = 0.65f),
            enabled = enabled,
            onScrub = onScrub,
            onSeek = onSeek,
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
        animationSpec = infiniteRepeatable(tween(BREATH_DURATION_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "audioPageBreathFactor",
    )
    return { breath.value }
}

@Composable
private fun PlaybackTimes(
    playback: AudioPlayback,
    pageKey: String,
    durationMillis: Long?,
    scrubFraction: Float?,
) {
    val isThisActive = playback.activeKey == pageKey
    val total = (if (isThisActive && playback.activeDurationMillis > 0L) playback.activeDurationMillis else durationMillis) ?: 0L
    val current = when {
        scrubFraction != null && total > 0L -> (total * scrubFraction.coerceIn(0f, 1f)).toLong()
        isThisActive -> playback.positionMillis
        else -> 0L
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = MediaFormatter.formatDurationMillis(current),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = Color.White.copy(alpha = 0.7f),
        )
        if (total > 0L) {
            Text(
                text = MediaFormatter.formatDurationMillis(total),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = Color.White.copy(alpha = 0.7f),
            )
        }
    }
}
