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
import com.metoly.metochat.core.model.media.ImageQuality
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_back
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_counter
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_edited
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_to_hd
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_to_standard
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTitlePill
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import com.metoly.metochat.feature.chat.impl.ui.media.VideoControlsHost
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPlayback
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** What the preview can ask of its host. */
internal class MediaPreviewActions(
    val onBack: () -> Unit,
    val onToggleQuality: (StagedAttachmentUi) -> Unit,
    val onEdit: (key: String, tool: ImageEditTool) -> Unit,
    val onRemove: (key: String) -> Unit,
    val onMove: (key: String, toIndex: Int) -> Unit,
    val onAddMore: () -> Unit,
    val onSend: (caption: String) -> Unit,
)

/**
 * The preview: the pager of photos and videos as the backdrop, glass over it — back, the
 * counter and the photo's quality and tools at the top; the strip and the caption at the
 * bottom. Pages keep clear of both, so a whole photo is always in view.
 */
@Composable
internal fun MediaEditorPreview(
    items: ImmutableList<StagedAttachmentUi>,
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
        )
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            VideoControlsHost(playback = activeVideo, chromeVisible = true, videoInset = bottomInset)
            MediaEditorTopBar(
                current = current,
                position = pagerState.currentPage + 1,
                count = items.size,
                actions = actions,
                modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { topHeightPx = it.height },
            )
            MediaEditorBottomBar(
                items = items,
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
) {
    HorizontalPager(
        state = pagerState,
        modifier = modifier,
        // Neighbours are composed only when swiped to: videos never load in the background.
        beyondViewportPageCount = 0,
        key = { index -> items[index].key },
    ) { index ->
        Box(modifier = Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset)) {
            MediaEditorPage(
                attachment = items[index],
                isCurrent = { pagerState.settledPage == index },
                onVideoActiveChange = onVideoActiveChange,
            )
        }
    }
}

/** Back, the counter (with "Edited" for a photo that has edits), and for a photo its quality and tools. */
@Composable
private fun MediaEditorTopBar(
    current: StagedAttachmentUi?,
    position: Int,
    count: Int,
    actions: MediaPreviewActions,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val counter = stringResource(Res.string.chat_media_editor_counter, position, count)
    val edited = stringResource(Res.string.chat_media_editor_edited)
    FloatingTopBar(actions.onBack, modifier, backLabel = stringResource(Res.string.chat_media_editor_back)) {
        val title = if (current?.edits != null) "$counter · $edited" else counter
        FloatingTitlePill(title = title, modifier = Modifier.weight(1f))
        if (current != null && current.kind == AttachmentKind.Image) {
            QualityButton(quality = current.quality) {
                haptics.toggled(isOn = current.quality != ImageQuality.High)
                actions.onToggleQuality(current)
            }
            ImageEditTool.entries.forEach { tool ->
                Spacer(modifier = Modifier.width(MetoSpacing.xs))
                val tint = MetoGlassDefaults.chromeTint
                MetoGlassIconButton(onClick = { actions.onEdit(current.key, tool) }, tint = tint) {
                    Icon(painter = painterResource(tool.icon), contentDescription = stringResource(tool.label))
                }
            }
        }
    }
}

/** HD lit in the primary colour when the photo goes out in high quality. */
@Composable
private fun QualityButton(quality: ImageQuality, onClick: () -> Unit) {
    val isHigh = quality == ImageQuality.High
    val label = stringResource(
        if (isHigh) Res.string.chat_media_editor_quality_to_standard else Res.string.chat_media_editor_quality_to_hd,
    )
    MetoGlassIconButton(onClick = onClick, tint = MetoGlassDefaults.chromeTint) {
        Icon(
            painter = painterResource(MetoIcons.Hd),
            contentDescription = label,
            tint = if (isHigh) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}
