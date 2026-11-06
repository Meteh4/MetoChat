@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoMessageField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_input_caption_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_send
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The bottom of the preview: the thumbnail strip, then the caption in the composer's own glass
 * field with the send button. The caption is the composer's text, so what was typed in the chat
 * is already here, and a caption typed here waits in the composer when the editor is closed.
 *
 * [notice] sits above the strip while the shown video has something to say about its size — that
 * it goes out as picked, or that it is too large to send (ADR 0044).
 */
@Composable
internal fun MediaEditorBottomBar(
    items: ImmutableList<StagedAttachmentUi>,
    posterOf: (StagedAttachmentUi) -> VideoFrameUi?,
    notice: VideoSendNotice?,
    currentIndex: Int,
    captionState: TextFieldState,
    onSelect: (index: Int) -> Unit,
    onRemove: (key: String) -> Unit,
    onMove: (key: String, toIndex: Int) -> Unit,
    onAddMore: () -> Unit,
    onSend: (caption: String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        notice?.let {
            VideoSendNoticeLine(
                notice = it,
                modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
            )
        }
        MediaEditorStrip(
            items = items,
            posterOf = posterOf,
            currentIndex = currentIndex,
            onSelect = onSelect,
            onRemove = onRemove,
            onMove = onMove,
            onAddMore = onAddMore,
            modifier = Modifier.fillMaxWidth().padding(bottom = MetoSpacing.sm),
        )
        MetoMessageField(
            state = captionState,
            placeholder = stringResource(Res.string.chat_input_caption_placeholder),
            inputTransformation = CaptionInputTransformation,
            glassTint = MetoGlassDefaults.chromeTint,
            // A tap on the preview puts the keyboard away (MediaEditorPreview), not a control here.
            hideKeyboardButton = false,
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            action = {
                FilledIconButton(
                    onClick = {
                        if (onSend(captionState.text.toString())) captionState.clearText()
                    },
                    enabled = items.isNotEmpty(),
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Send),
                        contentDescription = stringResource(Res.string.chat_media_editor_send),
                    )
                }
            },
        )
    }
}

private val CaptionInputTransformation: InputTransformation = InputTransformation.maxLength(MessageValidator.MAX_LENGTH)
