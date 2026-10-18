@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_done
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_trim_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_trim_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_about_size
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_pause
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_play
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingCard
import com.metoly.metochat.feature.chat.impl.ui.media.MediaContentUi
import com.metoly.metochat.feature.chat.impl.ui.media.PlaybackWindow
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPage
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPlayback
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The staged video, playing [window] (ADR 0028) with or without its sound as it is staged. */
@Composable
internal fun TrimVideo(
    attachment: StagedAttachmentUi,
    window: PlaybackWindow?,
    onPlaybackChange: (VideoPlayback?) -> Unit,
) {
    val uri = attachment.file.uri
    var current by remember { mutableStateOf<VideoPlayback?>(null) }
    VideoPage(
        video = remember(uri) { MediaContentUi.Video(thumbnail = null, playableUri = uri) },
        isCurrent = { true },
        quarterTurns = 0,
        onTap = { current?.togglePlayback() },
        onNeedPlayableUri = {},
        onActiveChange = { playback, isActive ->
            current = if (isActive) playback else current.takeUnless { it === playback }
            onPlaybackChange(current)
        },
        window = window,
        muted = attachment.videoEdits?.muted == true,
    )
}

/** Plays and pauses the kept part, over the card: the strip is the seek bar here. */
@Composable
internal fun TrimPlayPauseButton(playback: VideoPlayback, modifier: Modifier = Modifier) {
    val playing = playback.isPlaying
    MetoGlassIconButton(
        onClick = playback::togglePlayback,
        modifier = modifier.size(PlayButtonSize),
        tint = MetoGlassDefaults.chromeTint,
    ) {
        val label = if (playing) Res.string.media_viewer_pause else Res.string.media_viewer_play
        Icon(
            painter = painterResource(if (playing) MetoIcons.Pause else MetoIcons.PlayArrow),
            contentDescription = stringResource(label),
        )
    }
}

/** The times around the kept part and its size, the strip, a word of help, and Done. */
@Composable
internal fun VideoTrimCard(
    state: VideoTrimState,
    frames: ImmutableList<VideoFrameUi>,
    playback: VideoPlayback?,
    estimatedBytes: Long?,
    callbacks: TrimStripCallbacks,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val tooLarge = estimatedBytes != null && estimatedBytes > MessageLimits.MAX_FILE_BYTES
    var wasTooLarge by remember { mutableStateOf(tooLarge) }
    LaunchedEffect(tooLarge) {
        if (tooLarge && !wasTooLarge) haptics.error()
        wasTooLarge = tooLarge
    }

    val scheme = MaterialTheme.colorScheme
    val helpColor by animateColorAsState(
        targetValue = if (tooLarge) scheme.error else scheme.onSurfaceVariant,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "trimHelpColor",
    )

    FloatingCard(modifier = modifier) {
        TrimReadout(state = state, estimatedBytes = estimatedBytes, tooLarge = tooLarge)
        VideoTrimStrip(
            state = state,
            frames = frames,
            playheadFraction = { playback?.fraction ?: 0f },
            callbacks = callbacks,
            tooLarge = tooLarge,
        )
        AnimatedContent(targetState = tooLarge, label = "trimHelpText") { isOverLimit ->
            val help = if (isOverLimit) Res.string.chat_media_editor_trim_too_large else Res.string.chat_media_editor_trim_hint
            Text(
                text = stringResource(help),
                style = MaterialTheme.typography.bodySmall,
                color = helpColor,
            )
        }
        MetoPrimaryButton(
            text = stringResource(Res.string.chat_media_editor_done),
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.xs),
            enabled = !tooLarge,
        )
    }
}

/** Where the kept part starts and ends, and in the middle how long it is and about how large. */
@Composable
private fun TrimReadout(state: VideoTrimState, estimatedBytes: Long?, tooLarge: Boolean) {
    val style = MaterialTheme.typography.labelMedium
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val keptColor by animateColorAsState(
        targetValue = if (tooLarge) scheme.error else scheme.primary,
        animationSpec = motion.defaultEffectsSpec(),
        label = "trimKeptColor",
    )
    val sizeColor by animateColorAsState(
        targetValue = if (tooLarge) scheme.error else scheme.onSurfaceVariant,
        animationSpec = motion.defaultEffectsSpec(),
        label = "trimSizeColor",
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = MediaFormatter.preciseDuration(state.startMillis),
            style = style,
            color = scheme.onSurfaceVariant,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            Text(
                text = MediaFormatter.preciseDuration(state.keptMillis),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = keptColor,
            )
            if (estimatedBytes != null) {
                val size = MediaFormatter.fileSize(estimatedBytes)
                Text(
                    text = stringResource(Res.string.chat_media_editor_video_about_size, size),
                    style = style,
                    color = sizeColor,
                )
            }
        }
        Text(
            text = MediaFormatter.preciseDuration(state.endMillis),
            style = style,
            color = scheme.onSurfaceVariant,
        )
    }
}

private val PlayButtonSize = 56.dp
