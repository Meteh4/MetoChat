@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_audio_with_position
import com.metoly.metochat.feature.chat.impl.resources.chat_media_voice_with_position
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_audio
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_voice
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioSeekBar
import com.metoly.metochat.feature.chat.impl.ui.audio.VoiceWaveform
import com.metoly.metochat.feature.chat.impl.ui.audio.rememberAudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.AudioControlButton
import org.jetbrains.compose.resources.stringResource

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
    topInset: Dp,
    bottomInset: Dp,
    onTap: () -> Unit,
    onNeedPlayableUri: () -> Unit,
    /** This page's place in the viewer (1-based) and how many pages it has; `0` outside a pager. */
    position: Int = 0,
    positionCount: Int = 0,
) {
    val playback = rememberAudioPlayback()
    val currentIsCurrent by rememberUpdatedState(isCurrent)
    val currentAudio by rememberUpdatedState(audio)
    val currentOnNeedPlayableUri by rememberUpdatedState(onNeedPlayableUri)

    LaunchedEffect(pageKey, audio.playableUri, audio.isUnavailable) {
        when {
            audio.isUnavailable -> playback.cancelPreparing(pageKey)
            audio.playableUri != null -> if (currentIsCurrent()) playback.start(pageKey, audio.playableUri)
                else playback.cancelPreparing(pageKey)
            else -> Unit // Resolve only after an explicit play/seek, never just by opening the page.
        }
    }
    LaunchedEffect(playback) {
        snapshotFlow { currentIsCurrent() }.collect { current ->
            if (!current) {
                playback.pause()
                playback.cancelPreparing(pageKey)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        playback.pause()
        playback.cancelPreparing(pageKey)
    }

    val startPrepared: () -> Unit = {
        val uri = currentAudio.playableUri
        if (uri != null) playback.start(pageKey, uri) else currentOnNeedPlayableUri()
    }

    // A screen reader hears where the page is, the way a photo and a video page say it: the
    // artwork and the controls alone never say that this is the second of five.
    val description = if (positionCount > 0) {
        stringResource(
            if (audio.isVoice) Res.string.chat_media_voice_with_position else Res.string.chat_media_audio_with_position,
            position,
            positionCount,
        )
    } else {
        stringResource(if (audio.isVoice) Res.string.media_viewer_voice else Res.string.media_viewer_audio)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap)
            .semantics { contentDescription = description }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = topInset, bottom = bottomInset)
            .padding(horizontal = MetoSpacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        AudioPageContent(
            pageKey = pageKey,
            audio = audio,
            isPlaying = playback.activeKey == pageKey && playback.isPlaying,
            isPreparing = playback.preparingKey == pageKey,
            progress = { if (playback.activeKey == pageKey) playback.progress else 0f },
            positionMillis = { if (playback.activeKey == pageKey) playback.positionMillis else 0L },
            durationMillis = {
                playback.activeDurationMillis.takeIf { playback.activeKey == pageKey && it > 0L } ?: audio.durationMillis
            },
            onTogglePlay = {
                playback.toggle(pageKey, currentAudio.durationMillis ?: 0L, onPrepare = startPrepared)
            },
            onSeek = { fraction ->
                playback.seekOrStart(pageKey, fraction, currentAudio.durationMillis ?: 0L, onPrepare = startPrepared)
            },
            // Asking again after a failed fetch: the page returns to its spinner.
            onRetry = currentOnNeedPlayableUri,
        )
    }
}
