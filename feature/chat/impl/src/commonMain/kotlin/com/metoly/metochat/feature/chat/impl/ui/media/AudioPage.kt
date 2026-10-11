package com.metoly.metochat.feature.chat.impl.ui.media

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import com.metoly.metochat.core.designsystem.icon.MetoIcons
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
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ArtworkSize = 160.dp
private val ArtworkIconSize = 72.dp
private val PlayButtonSize = 72.dp
private val WaveformHeight = 56.dp
private val ControlsMaxWidth = 480.dp
private const val ARTWORK_ALPHA = 0.1f
private const val SECONDARY_ALPHA = 0.7f

/**
 * A voice message or audio file page: what it is, a waveform (voice) or seek bar (file), the
 * position and length, and a large play / pause button. It never starts by itself, and pauses
 * when swiped away or when the app goes to the background. Each page has its own player, so the
 * chat's player and other pages are unaffected. Tapping the background toggles the chrome.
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

    // Fetched as soon as the page shows, so a tap on play starts at once.
    LaunchedEffect(audio.playableUri, audio.isUnavailable) {
        when {
            audio.isUnavailable -> playback.cancelPreparing(pageKey)
            audio.playableUri == null -> currentOnNeedPlayableUri()
            // Play was tapped while the URL was on its way (ignored otherwise).
            else -> playback.start(pageKey, audio.playableUri)
        }
    }
    LaunchedEffect(playback) {
        snapshotFlow { isCurrent() }.collect { current -> if (!current) playback.pause() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playback.pause() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap)
            .statusBarsPadding()
            .padding(bottom = bottomInset)
            .padding(horizontal = MetoSpacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = ControlsMaxWidth).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = CircleShape, color = Color.White.copy(alpha = ARTWORK_ALPHA), contentColor = Color.White) {
                Box(modifier = Modifier.size(ArtworkSize), contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(if (audio.isVoice) MetoIcons.Mic else MetoIcons.Audiotrack),
                        contentDescription = null,
                        modifier = Modifier.size(ArtworkIconSize),
                    )
                }
            }
            Spacer(modifier = Modifier.height(MetoSpacing.xl))
            Text(
                text = audio.fileName ?: stringResource(Res.string.media_viewer_voice),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 1,
                // Keeps the extension visible: "Long song…name.mp3".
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

            val isActive = playback.activeKey == pageKey
            val progress = { if (playback.activeKey == pageKey) playback.progress else 0f }
            val seek = { fraction: Float -> playback.seek(pageKey, fraction) }
            if (audio.waveform.isNotEmpty()) {
                VoiceWaveform(
                    bars = audio.waveform,
                    progress = progress,
                    playedColor = Color.White,
                    enabled = isActive,
                    waveformHeightFraction = 1f,
                    onSeek = seek,
                    modifier = Modifier.fillMaxWidth().height(WaveformHeight),
                )
            } else {
                AudioSeekBar(
                    progress = progress,
                    enabled = isActive,
                    color = Color.White,
                    onSeek = seek,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            PlaybackTimes(playback = playback, pageKey = pageKey, durationMillis = audio.durationMillis)
            Spacer(modifier = Modifier.height(MetoSpacing.lg))

            if (audio.isUnavailable) {
                Text(
                    text = stringResource(Res.string.media_viewer_audio_error),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
            } else {
                PlayButton(
                    isPlaying = isActive && playback.isPlaying,
                    isPreparing = playback.preparingKey == pageKey,
                    onClick = {
                        playback.toggle(pageKey, currentAudio.durationMillis ?: 0L) {
                            // Otherwise it starts once the URL arrives (see above).
                            currentAudio.playableUri?.let { uri -> playback.start(pageKey, uri) }
                        }
                    },
                )
            }
        }
    }
}

/** Position and length; the only part that recomposes while playing. */
@Composable
private fun PlaybackTimes(playback: AudioPlayback, pageKey: String, durationMillis: Long?) {
    val isActive = playback.activeKey == pageKey
    val position = if (isActive) playback.positionMillis else 0L
    val duration = playback.activeDurationMillis.takeIf { isActive && it > 0 } ?: durationMillis
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = MediaFormatter.duration(position), style = MaterialTheme.typography.labelMedium, color = Color.White)
        Text(
            text = duration?.let(MediaFormatter::duration).orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
        )
    }
}

@Composable
private fun PlayButton(isPlaying: Boolean, isPreparing: Boolean, onClick: () -> Unit) {
    Box(modifier = Modifier.size(PlayButtonSize), contentAlignment = Alignment.Center) {
        if (isPreparing) {
            CircularProgressIndicator(color = Color.White)
        } else {
            FilledIconButton(
                onClick = onClick,
                modifier = Modifier.size(PlayButtonSize),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black),
            ) {
                Icon(
                    painter = painterResource(if (isPlaying) MetoIcons.Pause else MetoIcons.PlayArrow),
                    contentDescription = stringResource(if (isPlaying) Res.string.media_viewer_pause else Res.string.media_viewer_play),
                    modifier = Modifier.size(PlayButtonSize / 2),
                )
            }
        }
    }
}
