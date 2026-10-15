package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.model.media.ImageQuality
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_hd_off
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_hd_on
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_title
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MediaEditorUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The photo being edited and the tool it was opened with. */
private data class EditTarget(val key: String, val tool: ImageEditTool)

/**
 * The media editor (ADR 0024): the full screen the staged photos and videos open in, to be
 * looked at large, put in order, edited and captioned before they are sent. It is the preview
 * ([MediaEditorPreview]) until a photo's tool is tapped, then that photo's editor
 * ([ImageEditScreen]) until Done or Cancel. Back from the preview closes the editor; the files
 * stay staged above the composer. The editor's own toasts show over it, as it covers the chat.
 */
@Composable
internal fun MediaEditorScreen(
    editor: MediaEditorUi,
    attachments: ImmutableList<StagedAttachmentUi>,
    captionState: TextFieldState,
    toastState: MetoToastState,
    onAction: (ChatAction) -> Unit,
    onAddMore: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = remember(attachments) { attachments.filter { it.isMedia }.toImmutableList() }
    val pagerState = rememberPagerState(
        initialPage = items.indexOfFirst { it.key == editor.focusKey }.coerceAtLeast(0),
    ) { items.size }
    var editing by remember { mutableStateOf<EditTarget?>(null) }
    val haptics = rememberMetoHaptics()
    val title = stringResource(Res.string.chat_media_editor_title)
    val actions = rememberPreviewActions(attachments, items, toastState, onAction, onAddMore, onClose) { key, tool ->
        editing = EditTarget(key, tool)
    }

    // A file the chat just focused (newly added, or opened from the composer) comes into view.
    LaunchedEffect(editor.focusKey, editor.focusRevision) {
        val index = items.indexOfFirst { it.key == editor.focusKey }
        if (index >= 0 && index != pagerState.currentPage) pagerState.animateScrollToPage(index)
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = editing == null,
        onBackCompleted = onClose,
    )
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = editing,
        transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.defaultEffectsSpec()) },
        label = "mediaEditorMode",
        modifier = modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = title },
    ) { target ->
        val attachment = target?.let { t -> items.firstOrNull { it.key == t.key } }
        if (target != null && attachment != null) {
            ImageEditScreen(
                attachment = attachment,
                initialTool = target.tool,
                toastState = toastState,
                onApply = { edits, rendered ->
                    onAction(ChatAction.ApplyImageEdits(attachment.key, edits, rendered))
                    haptics.success()
                    editing = null
                },
                onClear = {
                    onAction(ChatAction.ClearImageEdits(attachment.key))
                    editing = null
                },
                onCancel = { editing = null },
            )
        } else {
            MediaEditorPreview(
                items = items,
                pagerState = pagerState,
                captionState = captionState,
                toastState = toastState,
                actions = actions,
            )
        }
    }
    // A photo removed while its editor is open (it cannot be, but the state must not hang) closes it.
    LaunchedEffect(items, editing) {
        if (editing != null && items.none { it.key == editing?.key }) editing = null
    }
}

/**
 * The preview's callbacks as chat actions. A move from the strip names a place among the media;
 * it becomes the place of that media file among all the staged files (documents included).
 */
@Composable
private fun rememberPreviewActions(
    attachments: ImmutableList<StagedAttachmentUi>,
    items: ImmutableList<StagedAttachmentUi>,
    toastState: MetoToastState,
    onAction: (ChatAction) -> Unit,
    onAddMore: () -> Unit,
    onClose: () -> Unit,
    onEdit: (key: String, tool: ImageEditTool) -> Unit,
): MediaPreviewActions {
    val scope = rememberCoroutineScope()
    val hdOn = stringResource(Res.string.chat_media_editor_quality_hd_on)
    val hdOff = stringResource(Res.string.chat_media_editor_quality_hd_off)
    return remember(attachments, items, toastState, onAction, onAddMore, onClose, onEdit, hdOn, hdOff) {
        MediaPreviewActions(
            onBack = onClose,
            onToggleQuality = { attachment ->
                val next = if (attachment.quality == ImageQuality.High) ImageQuality.Standard else ImageQuality.High
                onAction(ChatAction.SetAttachmentQuality(attachment.key, next))
                scope.launch { toastState.show(if (next == ImageQuality.High) hdOn else hdOff) }
            },
            onEdit = onEdit,
            onRemove = { key -> onAction(ChatAction.RemoveAttachment(key)) },
            onMove = { key, toIndex ->
                val targetKey = items.getOrNull(toIndex)?.key
                val stagedIndex = attachments.indexOfFirst { it.key == targetKey }
                if (stagedIndex >= 0) onAction(ChatAction.MoveAttachment(key, stagedIndex))
            },
            onAddMore = onAddMore,
            onSend = { caption -> onAction(ChatAction.SendMessage(caption)) },
        )
    }
}
