@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_redo
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_reset
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_trim_discard_body
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_trim_title
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_undo
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTitlePill
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import com.metoly.metochat.feature.chat.impl.ui.media.PlaybackWindow
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPlayback
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The trim of a staged video (ADR 0028): the video playing the kept part over a black backdrop,
 * with the glass chrome of the photo editor. Cancel, title, undo, redo and start over sit at the
 * top; the card with the times, the trim strip, a word of help and Done sit at the bottom.
 * Dragging a handle pauses the video on the frame under it, so the cut is made by eye; a tap on
 * the kept part goes there, and play loops the kept part. Nothing is rendered here: Done hands
 * the edits to the staged file, and the data layer cuts the video when the message is sent. Back
 * asks before changes are thrown away.
 */
@Composable
internal fun VideoTrimScreen(
    attachment: StagedAttachmentUi,
    preview: VideoPreviewUi?,
    onApply: (VideoEditsUi) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var playback by remember { mutableStateOf<VideoPlayback?>(null) }
    // The platform's reading of the length is the trim's truth; the player's does until it arrives.
    val durationMillis = preview?.durationMillis ?: playback?.durationMillis?.takeIf { it > 0 }
    val title = stringResource(Res.string.chat_media_editor_trim_title)
    Box(modifier = modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = title }) {
        if (durationMillis != null) {
            val initial = attachment.videoEdits ?: VideoEditsUi()
            val state = rememberVideoTrimState(attachment.key, durationMillis, initial)
            VideoTrimContent(
                attachment = attachment,
                preview = preview,
                state = state,
                playback = playback,
                onPlaybackChange = { playback = it },
                onApply = onApply,
                onCancel = onCancel,
            )
        } else {
            TrimVideo(attachment, window = null, onPlaybackChange = { playback = it })
            MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
            FloatingTopBar(onBack = onCancel, backLabel = stringResource(Res.string.chat_media_editor_cancel)) {}
        }
    }
}

@Composable
private fun VideoTrimContent(
    attachment: StagedAttachmentUi,
    preview: VideoPreviewUi?,
    state: VideoTrimState,
    playback: VideoPlayback?,
    onPlaybackChange: (VideoPlayback?) -> Unit,
    onApply: (VideoEditsUi) -> Unit,
    onCancel: () -> Unit,
) {
    val haptics = rememberMetoHaptics()
    var isDiscardDialogVisible by rememberSaveable { mutableStateOf(false) }
    val requestCancel = { if (state.hasChanges) isDiscardDialogVisible = true else onCancel() }
    val muted = attachment.videoEdits?.muted == true
    val callbacks = remember(state, playback) {
        TrimStripCallbacks(
            onGrab = { playback?.pause() },
            onScrub = { fraction -> playback?.scrubTo(fraction) },
            onRelease = { playback?.finish() },
            onTap = { fraction -> playback?.jumpTo(fraction) },
        )
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = !isDiscardDialogVisible,
        onBackCompleted = requestCancel,
    )
    VideoTrimLayout(
        attachment = attachment,
        state = state,
        frames = preview?.frames ?: persistentListOf(),
        playback = playback,
        estimatedBytes = attachment.copy(videoEdits = state.edits(muted)).estimatedSentBytes(preview),
        callbacks = callbacks,
        onPlaybackChange = onPlaybackChange,
        onDone = { onApply(state.edits(muted)) },
        onCancel = requestCancel,
    )
    if (isDiscardDialogVisible) {
        DiscardImageEditsDialog(
            body = stringResource(Res.string.chat_media_editor_trim_discard_body),
            onKeepEditing = { isDiscardDialogVisible = false },
            onDiscard = {
                isDiscardDialogVisible = false
                haptics.discarded()
                onCancel()
            },
        )
    }
}

/** The video as the backdrop, the glass chrome over it; the video keeps clear of the chrome. */
@Composable
private fun VideoTrimLayout(
    attachment: StagedAttachmentUi,
    state: VideoTrimState,
    frames: ImmutableList<VideoFrameUi>,
    playback: VideoPlayback?,
    estimatedBytes: Long?,
    callbacks: TrimStripCallbacks,
    onPlaybackChange: (VideoPlayback?) -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val backdrop = rememberMetoBackdropState()
    val density = LocalDensity.current
    var topHeightPx by remember { mutableIntStateOf(0) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val window = PlaybackWindow(state.startMillis, state.endMillis.takeIf { it < state.durationMillis })
    Box(modifier = Modifier.fillMaxSize()) {
        // The video is the backdrop of all the glass over it, so the glass is a sibling, never a child.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .metoBackdropSource(backdrop)
                .padding(top = with(density) { topHeightPx.toDp() }, bottom = with(density) { cardHeightPx.toDp() }),
        ) {
            TrimVideo(attachment, window = window, onPlaybackChange = onPlaybackChange)
        }
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            VideoTrimTopBar(
                state = state,
                onCancel = onCancel,
                modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { topHeightPx = it.height },
            )
            Column(
                modifier = Modifier.align(Alignment.BottomCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                playback?.let { TrimPlayPauseButton(it, modifier = Modifier.padding(bottom = MetoSpacing.md)) }
                VideoTrimCard(
                    state = state,
                    frames = frames,
                    playback = playback,
                    estimatedBytes = estimatedBytes,
                    callbacks = callbacks,
                    onDone = onDone,
                    modifier = Modifier.onSizeChanged { cardHeightPx = it.height },
                )
            }
        }
    }
}

@Composable
private fun VideoTrimTopBar(
    state: VideoTrimState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    FloatingTopBar(
        onBack = onCancel,
        modifier = modifier,
        backLabel = stringResource(Res.string.chat_media_editor_cancel),
    ) {
        FloatingTitlePill(
            title = stringResource(Res.string.chat_media_editor_trim_title),
            modifier = Modifier.weight(1f),
        )
        MetoGlassIconButton(
            onClick = { if (state.undo()) haptics.selectionChanged() },
            tint = MetoGlassDefaults.chromeTint,
            enabled = state.canUndo,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Undo),
                contentDescription = stringResource(Res.string.chat_media_editor_undo),
            )
        }
        Spacer(modifier = Modifier.width(MetoSpacing.xs))
        MetoGlassIconButton(
            onClick = { if (state.redo()) haptics.selectionChanged() },
            tint = MetoGlassDefaults.chromeTint,
            enabled = state.canRedo,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Redo),
                contentDescription = stringResource(Res.string.chat_media_editor_redo),
            )
        }
        Spacer(modifier = Modifier.width(MetoSpacing.xs))
        MetoGlassIconButton(
            onClick = {
                state.reset()
                haptics.discarded()
            },
            tint = MetoGlassDefaults.chromeTint,
            enabled = !state.isWhole,
        ) {
            Icon(
                painter = painterResource(MetoIcons.History),
                contentDescription = stringResource(Res.string.chat_media_editor_reset),
            )
        }
    }
}
