@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.designsystem.keyboard.rememberTapToDismissKeyboard
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_back
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_counter
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_edited
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_mute
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_to_hd
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_to_standard
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_tool_trim
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_unmute
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_quality_to_hd
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_quality_to_standard
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTitlePill
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import com.metoly.metochat.feature.chat.impl.ui.media.VideoControlsHost
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPlayback
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** What the preview can ask of its host. */
internal class MediaPreviewActions(
    val onBack: () -> Unit,
    val onToggleQuality: (StagedAttachmentUi) -> Unit,
    val onToggleMute: (StagedAttachmentUi) -> Unit,
    val onEdit: (key: String, tool: ImageEditTool) -> Unit,
    val onTrim: (key: String) -> Unit,
    val onRemove: (key: String) -> Unit,
    val onMove: (key: String, toIndex: Int) -> Unit,
    val onAddMore: () -> Unit,
    val onSend: (caption: String) -> Boolean,
)

/**
 * The preview: the pager of photos and videos as the backdrop, with glass over it. At the top sit
 * back, the counter, and the file's quality and tools (a photo's crop, drawing and text; a
 * video's sound and trim where videos can be edited, [canEditVideos]). The strip and the caption
 * sit at the bottom, with [noticeOf]'s line when the current video needs a word about its size
 * (ADR 0044). Pages keep clear of both, so a whole photo is always in view.
 */
@Composable
internal fun MediaEditorPreview(
    items: ImmutableList<StagedAttachmentUi>,
    posterOf: (StagedAttachmentUi) -> VideoFrameUi?,
    noticeOf: (StagedAttachmentUi) -> VideoSendNotice?,
    canEditVideos: Boolean,
    pagerState: PagerState,
    captionState: TextFieldState,
    toastState: MetoToastState,
    actions: MediaPreviewActions,
) {
    val backdrop = rememberMetoBackdropState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var topHeightPx by remember { mutableIntStateOf(0) }
    var bottomHeightPx by remember { mutableIntStateOf(0) }
    var activeVideo by remember { mutableStateOf<VideoPlayback?>(null) }
    val topInset = with(density) { topHeightPx.toDp() }
    val bottomInset = with(density) { bottomHeightPx.toDp() }
    val current = items.getOrNull(pagerState.currentPage)

    Box(modifier = Modifier.fillMaxSize()) {
        MediaPager(
            items = items,
            pagerState = pagerState,
            topInset = topInset,
            bottomInset = bottomInset,
            modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop).background(Color.Black),
            onVideoActiveChange = { playback, isActive ->
                activeVideo = if (isActive) playback else activeVideo.takeUnless { it === playback }
            },
            // A tap on the photo or the video puts the caption's keyboard away (nothing scrolls here).
            onPageTap = rememberTapToDismissKeyboard {},
        )
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            VideoControlsHost(playback = activeVideo, chromeVisible = true, videoInset = bottomInset)
            MediaEditorTopBar(
                current = current,
                position = pagerState.currentPage + 1,
                count = items.size,
                canEditVideos = canEditVideos,
                actions = actions,
                modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { topHeightPx = it.height },
            )
            MediaEditorBottomBar(
                items = items,
                posterOf = posterOf,
                notice = current?.let(noticeOf),
                currentIndex = pagerState.currentPage,
                captionState = captionState,
                onSelect = { index -> scope.launch { pagerState.animateScrollToPage(index) } },
                onRemove = actions.onRemove,
                onMove = actions.onMove,
                onAddMore = actions.onAddMore,
                onSend = actions.onSend,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .onSizeChanged { bottomHeightPx = it.height },
            )
            MetoToastHost(
                state = toastState,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + MetoSpacing.lg),
            )
        }
    }
}

@Composable
private fun MediaPager(
    items: ImmutableList<StagedAttachmentUi>,
    pagerState: PagerState,
    topInset: Dp,
    bottomInset: Dp,
    modifier: Modifier,
    onVideoActiveChange: (playback: VideoPlayback, isActive: Boolean) -> Unit,
    onPageTap: () -> Unit,
) {
    HorizontalPager(
        state = pagerState,
        modifier = modifier,
        // Neighbors are composed only when swiped to: videos never load in the background.
        beyondViewportPageCount = 0,
        key = { index -> items[index].key },
    ) { index ->
        Box(modifier = Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset)) {
            MediaEditorPage(
                attachment = items[index],
                isCurrent = { pagerState.settledPage == index },
                onVideoActiveChange = onVideoActiveChange,
                onTap = onPageTap,
            )
        }
    }
}

/**
 * Back, the counter (with "Edited" for a file that has edits), and the file's quality and tools:
 * a photo's crop, drawing and text; a video's sound and trim.
 */
@Composable
private fun MediaEditorTopBar(
    current: StagedAttachmentUi?,
    position: Int,
    count: Int,
    canEditVideos: Boolean,
    actions: MediaPreviewActions,
    modifier: Modifier = Modifier,
) {
    val counter = stringResource(Res.string.chat_media_editor_counter, position, count)
    val edited = stringResource(Res.string.chat_media_editor_edited)
    FloatingTopBar(actions.onBack, modifier, backLabel = stringResource(Res.string.chat_media_editor_back)) {
        val title = if (current?.isEdited == true) "$counter · $edited" else counter
        FloatingTitlePill(title = title, modifier = Modifier.weight(1f))
        if (current != null) {
            when (current.kind) {
                AttachmentKind.Image -> PhotoTools(current, actions)
                AttachmentKind.Video -> if (canEditVideos) VideoTools(current, actions)
                AttachmentKind.Audio, AttachmentKind.Document -> Unit
            }
        }
    }
}

@Composable
private fun PhotoTools(current: StagedAttachmentUi, actions: MediaPreviewActions) {
    val haptics = rememberMetoHaptics()
    QualityButton(quality = current.quality, isVideo = false) {
        haptics.toggled(isOn = current.quality != MediaQuality.High)
        actions.onToggleQuality(current)
    }
    ImageEditTool.entries.forEach { tool ->
        Spacer(modifier = Modifier.width(MetoSpacing.xs))
        MetoGlassIconButton(onClick = { actions.onEdit(current.key, tool) }, tint = MetoGlassDefaults.chromeTint) {
            Icon(painter = painterResource(tool.icon), contentDescription = stringResource(tool.label))
        }
    }
}

/** HD, the sound (lit when it is left out) and the trim tool (ADR 0028). */
@Composable
private fun VideoTools(current: StagedAttachmentUi, actions: MediaPreviewActions) {
    val haptics = rememberMetoHaptics()
    val muted = current.videoEdits?.muted == true
    QualityButton(quality = current.quality, isVideo = true) {
        haptics.toggled(isOn = current.quality != MediaQuality.High)
        actions.onToggleQuality(current)
    }
    Spacer(modifier = Modifier.width(MetoSpacing.xs))
    MetoGlassIconButton(
        onClick = {
            haptics.toggled(isOn = !muted)
            actions.onToggleMute(current)
        },
        tint = MetoGlassDefaults.chromeTint,
    ) {
        Icon(
            painter = painterResource(if (muted) MetoIcons.VolumeOff else MetoIcons.VolumeUp),
            contentDescription = stringResource(
                if (muted) Res.string.chat_media_editor_unmute else Res.string.chat_media_editor_mute,
            ),
            tint = if (muted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
    Spacer(modifier = Modifier.width(MetoSpacing.xs))
    MetoGlassIconButton(onClick = { actions.onTrim(current.key) }, tint = MetoGlassDefaults.chromeTint) {
        Icon(
            painter = painterResource(MetoIcons.ContentCut),
            contentDescription = stringResource(Res.string.chat_media_editor_tool_trim),
            tint = if (current.videoEdits?.isTrimmed == true) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

/** HD lit in the primary color when the file goes out in high quality. */
@Composable
private fun QualityButton(quality: MediaQuality, isVideo: Boolean, onClick: () -> Unit) {
    val isHigh = quality == MediaQuality.High
    val label = stringResource(
        when {
            isVideo && isHigh -> Res.string.chat_media_editor_video_quality_to_standard
            isVideo -> Res.string.chat_media_editor_video_quality_to_hd
            isHigh -> Res.string.chat_media_editor_quality_to_standard
            else -> Res.string.chat_media_editor_quality_to_hd
        },
    )
    MetoGlassIconButton(onClick = onClick, tint = MetoGlassDefaults.chromeTint) {
        Icon(
            painter = painterResource(MetoIcons.Hd),
            contentDescription = label,
            tint = if (isHigh) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}
