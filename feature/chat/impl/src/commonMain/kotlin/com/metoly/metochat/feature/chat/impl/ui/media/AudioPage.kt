@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoIconDiscDefaults
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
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
import org.jetbrains.compose.resources.stringResource

private val ArtworkSize = 160.dp
private val PlayButtonSize = 72.dp
private val WaveformHeight = 56.dp
private val ControlsMaxWidth = 480.dp
private const val SECONDARY_ALPHA = 0.7f
private const val BREATH_DURATION_MILLIS = 1_600
private const val BREATH_MIN_LIGHT = 0.72f

/**
 * A voice message or audio file page: a radial-lit [MetoIconDisc] artwork, title, details, an
 * interactive [VoiceWaveform] (voice) or [AudioSeekBar] (file), live position and length, and a
 * large radial-lit play / pause disc ([AudioControlButton]). It never starts by itself, and pauses
 * when swiped away or when the app goes to the background.
 */
@Composable
internal fun AudioPage(
    pageKey: String,
    audio: MediaContentUi.Audio,
    isCurrent: () -> Boolean,
    bottomInset: Dp,
    onTap: () -> Unit,
    onNeedPlayableUri: () -> Unit,
) {
    val playback = rememberAudioPlayback()
    val currentAudio by rememberUpdatedState(audio)
    val currentOnNeedPlayableUri by rememberUpdatedState(onNeedPlayableUri)

    LaunchedEffect(audio.playableUri, audio.isUnavailable) {
        when {
            audio.isUnavailable -> playback.cancelPreparing(pageKey)
            audio.playableUri == null -> currentOnNeedPlayableUri()
            else -> playback.start(pageKey, audio.playableUri)
        }
    }
    LaunchedEffect(playback) {
        snapshotFlow { isCurrent() }.collect { current -> if (!current) playback.pause() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playback.pause() }

    val startPrepared: () -> Unit = {
        val uri = currentAudio.playableUri
        if (uri != null) playback.start(pageKey, uri) else currentOnNeedPlayableUri()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap)
            .statusBarsPadding()
            .padding(bottom = bottomInset)
            .padding(horizontal = MetoSpacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        AudioPageContent(
            pageKey = pageKey,
            audio = audio,
            playback = playback,
            onTogglePlay = {
                playback.toggle(pageKey, currentAudio.durationMillis ?: 0L, onPrepare = startPrepared)
            },
            onSeek = { fraction ->
                playback.seekOrStart(pageKey, fraction, currentAudio.durationMillis ?: 0L, onPrepare = startPrepared)
            },
        )
    }
}

@Composable
private fun AudioPageContent(
    pageKey: String,
    audio: MediaContentUi.Audio,
    playback: AudioPlayback,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    val isActive = playback.activeKey == pageKey
    val isPreparing = playback.preparingKey == pageKey
    val isPlaying = isActive && playback.isPlaying
    val progress = if (isActive) playback.progress else 0f
    val accentColor = if (audio.isVoice) MaterialTheme.colorScheme.primary else MetoAttachmentColors.Audio
    val artworkBreath = rememberPageBreath(active = isPlaying)
    var scrubFraction by remember(pageKey) { mutableStateOf<Float?>(null) }

    Column(
        modifier = Modifier.widthIn(max = ControlsMaxWidth).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MetoIconDisc(
            icon = if (audio.isVoice) MetoIcons.Mic else MetoIcons.Audiotrack,
            tint = accentColor,
            size = ArtworkSize,
            lightIntensity = {
                val base = if (isPlaying) MetoIconDiscDefaults.PRESSED_LIGHT else MetoIconDiscDefaults.IDLE_LIGHT
                base * artworkBreath()
            },
        )
        Spacer(modifier = Modifier.height(MetoSpacing.xl))
        Text(
            text = audio.fileName ?: stringResource(Res.string.media_viewer_voice),
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        if (audio.details.isNotEmpty()) {
            Text(
                text = audio.details,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = SECONDARY_ALPHA),
            )
        }
        Spacer(modifier = Modifier.height(MetoSpacing.xl))
        AudioPageSeekControl(
            audio = audio,
            progress = progress,
            accentColor = accentColor,
            enabled = !audio.isUnavailable && !isPreparing,
            isPlaying = isPlaying,
            onScrub = { fraction -> scrubFraction = fraction },
            onSeek = onSeek,
        )
        PlaybackTimes(
            playback = playback,
            pageKey = pageKey,
            durationMillis = audio.durationMillis,
            scrubFraction = scrubFraction,
        )
        Spacer(modifier = Modifier.height(MetoSpacing.lg))
        if (audio.isUnavailable) {
            Text(
                text = stringResource(Res.string.media_viewer_audio_error),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
        } else {
            val playLabel = stringResource(Res.string.media_viewer_play)
            val pauseLabel = stringResource(Res.string.media_viewer_pause)
            AudioControlButton(
                download = MediaDownloadUi.Downloaded(localPath = ""),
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
            inactiveColor = Color.White.copy(alpha = 0.3f),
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
            inactiveColor = Color.White.copy(alpha = 0.65f),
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
        animationSpec = infiniteRepeatable(tween(BREATH_DURATION_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "audioPageBreathFactor",
    )
    return { breath.value }
}

/** Position and length; only this row recomposes while playing or scrubbing. */
@Composable
private fun PlaybackTimes(
    playback: AudioPlayback,
    pageKey: String,
    durationMillis: Long?,
    scrubFraction: Float?,
) {
    val isActive = playback.activeKey == pageKey
    val duration = playback.activeDurationMillis.takeIf { isActive && it > 0L } ?: durationMillis
    val position = when {
        scrubFraction != null && duration != null && duration > 0L -> (duration * scrubFraction.coerceIn(0f, 1f)).toLong()
        isActive -> playback.positionMillis
        else -> 0L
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
