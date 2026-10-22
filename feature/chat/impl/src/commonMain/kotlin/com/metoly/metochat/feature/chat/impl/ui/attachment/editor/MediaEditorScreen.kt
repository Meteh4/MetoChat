@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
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
import com.metoly.metochat.core.domain.media.video.VideoCompressionPolicy
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_hd_off
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_quality_hd_on
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_title
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_about_size
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_quality_hd_off
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_quality_hd_on
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_sound_off
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_sound_on
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.MediaEditorUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** The file being edited: a photo with the tool it was opened with, or a video being trimmed. */
private sealed interface EditTarget {
    val key: String

    data class Photo(override val key: String, val tool: ImageEditTool) : EditTarget

    data class Video(override val key: String) : EditTarget
}

/**
 * The media editor (ADR 0024, ADR 0028): the full screen the staged photos and videos open in,
 * to be looked at large, put in order, edited and captioned before they are sent. It shows the
 * preview ([MediaEditorPreview]) until a photo's tool is tapped (opening [ImageEditScreen] until
 * Done or Cancel) or a video's trim is tapped (opening [VideoTrimScreen]). Back from the preview
 * closes the editor; the files stay staged above the composer. The editor's own toasts show over
 * it, as it covers the chat.
 */
@Composable
internal fun MediaEditorScreen(
    editor: MediaEditorUi,
    attachments: ImmutableList<StagedAttachmentUi>,
    videoPreviews: ImmutableList<VideoPreviewUi>,
    canEditVideos: Boolean,
    canCompressVideos: Boolean,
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
    val title = stringResource(Res.string.chat_media_editor_title)
    val previewOf = remember(videoPreviews) {
        { attachment: StagedAttachmentUi -> videoPreviews.firstOrNull { it.key == attachment.key } }
    }
    val noticeOf = remember(videoPreviews, canCompressVideos) {
        { attachment: StagedAttachmentUi -> videoSendNotice(attachment, previewOf(attachment), canCompressVideos) }
    }
    val actions = rememberPreviewActions(
        attachments = attachments,
        items = items,
        previewOf = previewOf,
        toastState = toastState,
        onAction = onAction,
        onAddMore = onAddMore,
        onClose = onClose,
        onEdit = { target -> editing = target },
    )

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
        MediaEditorMode(
            target = target,
            items = items,
            previewOf = previewOf,
            noticeOf = noticeOf,
            canEditVideos = canEditVideos,
            pagerState = pagerState,
            captionState = captionState,
            toastState = toastState,
            actions = actions,
            onAction = onAction,
            onDone = { editing = null },
        )
    }
    // A file removed while its editor is open (it cannot be, but the state must not hang) closes it.
    LaunchedEffect(items, editing) {
        if (editing != null && items.none { it.key == editing?.key }) editing = null
    }
}

/** One mode of the editor: a photo's editor, a video's trim, or the preview. */
@Composable
private fun MediaEditorMode(
    target: EditTarget?,
    items: ImmutableList<StagedAttachmentUi>,
    previewOf: (StagedAttachmentUi) -> VideoPreviewUi?,
    noticeOf: (StagedAttachmentUi) -> VideoSendNotice?,
    canEditVideos: Boolean,
    pagerState: PagerState,
    captionState: TextFieldState,
    toastState: MetoToastState,
    actions: MediaPreviewActions,
    onAction: (ChatAction) -> Unit,
    onDone: () -> Unit,
) {
    val haptics = rememberMetoHaptics()
    val attachment = target?.let { t -> items.firstOrNull { it.key == t.key } }
    if (target != null && attachment != null) {
        when (target) {
            is EditTarget.Photo -> ImageEditScreen(
                attachment = attachment,
                initialTool = target.tool,
                toastState = toastState,
                onApply = { edits, rendered ->
                    onAction(ChatAction.ApplyImageEdits(attachment.key, edits, rendered))
                    haptics.success()
                    onDone()
                },
                onClear = {
                    onAction(ChatAction.ClearImageEdits(attachment.key))
                    onDone()
                },
                onCancel = onDone,
            )
            is EditTarget.Video -> VideoTrimScreen(
                attachment = attachment,
                preview = previewOf(attachment),
                onApply = { edits ->
                    onAction(ChatAction.SetVideoEdits(attachment.key, edits.takeUnless { it.isIdentity }))
                    haptics.success()
                    onDone()
                },
                onCancel = onDone,
            )
        }
    } else {
        MediaEditorPreview(
            items = items,
            posterOf = { item -> previewOf(item)?.frameAt(item.videoEdits?.trimStartMillis ?: 0L) },
            noticeOf = noticeOf,
            canEditVideos = canEditVideos,
            pagerState = pagerState,
            captionState = captionState,
            toastState = toastState,
            actions = actions,
        )
    }
}

/**
 * The preview's callbacks as chat actions. A move from the strip names a place among the media;
 * it becomes the place of that media file among all the staged files (documents included). A
 * video's quality and sound toasts tell about how large it will be ([VideoCompressionPolicy]).
 */
@Composable
private fun rememberPreviewActions(
    attachments: ImmutableList<StagedAttachmentUi>,
    items: ImmutableList<StagedAttachmentUi>,
    previewOf: (StagedAttachmentUi) -> VideoPreviewUi?,
    toastState: MetoToastState,
    onAction: (ChatAction) -> Unit,
    onAddMore: () -> Unit,
    onClose: () -> Unit,
    onEdit: (EditTarget) -> Unit,
): MediaPreviewActions {
    val scope = rememberCoroutineScope()
    return remember(attachments, items, previewOf, toastState, onAction, onAddMore, onClose, onEdit) {
        MediaPreviewActions(
            onBack = onClose,
            onToggleQuality = { attachment ->
                val next = if (attachment.quality == MediaQuality.High) MediaQuality.Standard else MediaQuality.High
                onAction(ChatAction.SetAttachmentQuality(attachment.key, next))
                val changed = attachment.copy(quality = next)
                scope.launch { toastState.show(qualityToast(changed, previewOf(changed))) }
            },
            onToggleMute = { attachment ->
                val edits = (attachment.videoEdits ?: VideoEditsUi()).let { it.copy(muted = !it.muted) }
                onAction(ChatAction.SetVideoEdits(attachment.key, edits.takeUnless { it.isIdentity }))
                val changed = attachment.copy(videoEdits = edits)
                scope.launch { toastState.show(soundToast(changed, previewOf(changed))) }
            },
            onEdit = { key, tool -> onEdit(EditTarget.Photo(key, tool)) },
            onTrim = { key -> onEdit(EditTarget.Video(key)) },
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

/**
 * The toast of the quality button: for a video, with about how large it will be when that is
 * known ([estimatedSentBytes]).
 */
private suspend fun qualityToast(attachment: StagedAttachmentUi, preview: VideoPreviewUi?): String {
    val isHigh = attachment.quality == MediaQuality.High
    val isVideo = attachment.kind == AttachmentKind.Video
    val text = when {
        isVideo && isHigh -> Res.string.chat_media_editor_video_quality_hd_on
        isVideo -> Res.string.chat_media_editor_video_quality_hd_off
        isHigh -> Res.string.chat_media_editor_quality_hd_on
        else -> Res.string.chat_media_editor_quality_hd_off
    }
    return if (isVideo) withSize(getString(text), attachment, preview) else getString(text)
}

/** The toast of the sound button, with about how large the video will be when that is known. */
private suspend fun soundToast(attachment: StagedAttachmentUi, preview: VideoPreviewUi?): String {
    val muted = attachment.videoEdits?.muted == true
    val text = if (muted) Res.string.chat_media_editor_video_sound_off else Res.string.chat_media_editor_video_sound_on
    return withSize(getString(text), attachment, preview)
}

private suspend fun withSize(text: String, attachment: StagedAttachmentUi, preview: VideoPreviewUi?): String {
    val bytes = attachment.estimatedSentBytes(preview) ?: return text
    return "$text ${getString(Res.string.chat_media_editor_video_about_size, MediaFormatter.fileSize(bytes))}"
}

/**
 * About how many bytes the staged video comes to when sent as it is staged, from what was read
 * of it; `null` until its length is known. An HDR video is never re-encoded (ADR 0043 §3), so its
 * estimate stays at the source's own rate.
 */
internal fun StagedAttachmentUi.estimatedSentBytes(preview: VideoPreviewUi?): Long? {
    val sourceDuration = preview?.durationMillis?.takeIf { it > 0 } ?: return null
    val edits = videoEdits ?: VideoEditsUi()
    return VideoCompressionPolicy.estimateSentBytes(
        sourceBytes = file.sizeBytes,
        sourceDurationMillis = sourceDuration,
        shortSide = preview.shortSide,
        durationMillis = edits.keptDurationMillis(sourceDuration),
        quality = quality,
        muted = edits.muted,
        // An HDR picture is copied as recorded, so the estimate cannot promise a reduction.
        allowsReencoding = preview?.isHdr != true,
    )
}
