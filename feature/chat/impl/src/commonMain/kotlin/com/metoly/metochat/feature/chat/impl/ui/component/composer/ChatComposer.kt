@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.metoly.metochat.core.designsystem.component.MetoMessageField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.feature.chat.impl.platform.sendsOnEnterKey
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_attach
import com.metoly.metochat.feature.chat.impl.resources.chat_action_record
import com.metoly.metochat.feature.chat.impl.resources.chat_action_save_edit
import com.metoly.metochat.feature.chat.impl.resources.chat_action_send
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_close
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_editing
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_replying_to
import com.metoly.metochat.feature.chat.impl.resources.chat_input_caption_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_input_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_recording_send
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_you
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ReplyQuote
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val MessageInputTransformation: InputTransformation = InputTransformation.maxLength(MessageValidator.MAX_LENGTH)

/**
 * The glass message field, with the quoted message, the picked files and the attachment and
 * send / record buttons all inside it. It floats over the message list (which shows through).
 *
 * - The text stays in [state] (R-PERF-10): typing recomposes only this composable, and
 *   [ComposerActions.onTextChanged] reports edits (for the typing indicator and the stored draft)
 *   without putting the text into the ViewModel state.
 * - The attachment button opens the attachment choices in the glass header ([AttachChoices]) and
 *   turns into a close button while they show; a choice closes them again.
 * - Picked files show above the text; the text becomes their caption.
 * - While replying or editing ([mode]), the quoted / edited message shows above the text with a
 *   button that cancels it. Editing sends with a check mark and never records.
 * - With an empty field and nothing attached, the button records a voice message
 *   ([ComposerActions.onRecordRequested]); while recording, the field turns into a [RecordingBar]
 *   and the button sends the recording.
 */
@Composable
internal fun ChatComposer(
    state: TextFieldState,
    attachments: ImmutableList<StagedAttachmentUi>,
    videoPreviews: ImmutableList<VideoPreviewUi>,
    canRecordVoice: Boolean,
    recording: () -> RecordingUi?,
    mode: ComposerModeUi,
    peerName: String,
    isAttachMenuOpen: Boolean,
    pickers: AttachmentPickers,
    focusRequester: FocusRequester,
    actions: ComposerActions,
    modifier: Modifier = Modifier,
) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotBlank() } }
    val isRecording by remember(recording) { derivedStateOf { recording() != null } }
    val currentOnTextChanged by rememberUpdatedState(actions.onTextChanged)
    val editing = mode as? ComposerModeUi.Editing

    LaunchedEffect(state) {
        // Every edit counts (typing heartbeat and the draft), not only blank/non-blank switches.
        snapshotFlow { state.text.toString() }
            .distinctUntilChanged()
            .drop(1)
            .collect { text -> currentOnTextChanged(text) }
    }

    // An emptied caption is a valid edit (it removes the caption).
    val canSend = hasText || attachments.isNotEmpty() || editing?.isCaption == true
    val send = {
        actions.onSend(state.text.toString())
        state.clearText()
    }

    val motion = MaterialTheme.motionScheme
    MetoMessageField(
        state = state,
        placeholder = stringResource(
            if (attachments.isEmpty() || editing != null) Res.string.chat_input_placeholder else Res.string.chat_input_caption_placeholder,
        ),
        inputTransformation = MessageInputTransformation,
        header = {
            Column {
                AnimatedVisibility(
                    visible = isAttachMenuOpen && !isRecording,
                    enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                    exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
                ) {
                    AttachChoices(
                        pickers = pickers,
                        onPickMedia = actions.onPickMedia,
                        onTakePhoto = actions.onTakePhoto,
                        onPickDocuments = actions.onPickDocuments,
                        onPickAudio = actions.onPickAudio,
                        onPickLocation = actions.onPickLocation,
                        onPickSticker = actions.onPickSticker,
                        onPickPoll = actions.onPickPoll,
                    )
                }
                ComposerModeBar(
                    mode = if (isRecording) ComposerModeUi.Compose else mode,
                    peerName = peerName,
                    onCancel = actions.onCancelMode,
                )
                AnimatedVisibility(
                    visible = attachments.isNotEmpty() && !isRecording && editing == null,
                    enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                    exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
                ) {
                    StagedAttachments(
                        attachments = attachments,
                        videoPreviews = videoPreviews,
                        onRemove = actions.onRemoveAttachment,
                        onOpen = actions.onOpenAttachment,
                        modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.md),
                    )
                }
            }
        },
        replacement = if (isRecording) {
            { RecordingBar(recording = recording, onCancel = { actions.onStopRecording(false) }) }
        } else {
            null
        },
        trailingIcon = if (editing != null || isRecording) {
            null
        } else {
            { AttachButton(isMenuOpen = isAttachMenuOpen, onClick = actions.onToggleAttachMenu) }
        },
        action = {
            val showMic = canRecordVoice && editing == null && !hasText && attachments.isEmpty() && !isRecording
            ComposerButton(
                icon = when {
                    showMic -> ComposerIcon.Mic
                    editing != null -> ComposerIcon.Save
                    else -> ComposerIcon.Send
                },
                isRecording = isRecording,
                enabled = isRecording || showMic || canSend,
                onClick = {
                    when {
                        isRecording -> actions.onStopRecording(true)
                        showMic -> actions.onRecordRequested()
                        else -> send()
                    }
                },
            )
        },
        modifier = modifier
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm)
            .focusRequester(focusRequester)
            .onFocusChanged { focus -> actions.onFieldFocusChanged(focus.isFocused || focus.hasFocus) }
            // Desktop: Enter sends, Shift+Enter is a new line (the field gets only the latter).
            .onPreviewKeyEvent { event ->
                val isPlainEnter = (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed
                if (!sendsOnEnterKey || !isPlainEnter || isRecording) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && canSend) send()
                true
            },
    )
}

/** Send, record or save, inside the field's end cap; the new icon pops in as the old one shrinks away. */
@Composable
private fun ComposerButton(icon: ComposerIcon, isRecording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    FilledIconButton(onClick = onClick, enabled = enabled) {
        AnimatedContent(
            targetState = icon,
            transitionSpec = { iconSwap(motion) },
            contentAlignment = Alignment.Center,
            label = "composerButton",
        ) { current ->
            Icon(
                painter = painterResource(
                    when (current) {
                        ComposerIcon.Mic -> MetoIcons.Mic
                        ComposerIcon.Save -> MetoIcons.Check
                        ComposerIcon.Send -> MetoIcons.Send
                    },
                ),
                contentDescription = stringResource(
                    when {
                        current == ComposerIcon.Mic -> Res.string.chat_action_record
                        isRecording -> Res.string.chat_recording_send
                        current == ComposerIcon.Save -> Res.string.chat_action_save_edit
                        else -> Res.string.chat_action_send
                    },
                ),
            )
        }
    }
}

private enum class ComposerIcon { Mic, Send, Save }

private const val ICON_SWAP_SCALE = 0.5f

/**
 * One icon replacing another in the same button. An extension of the transition scope because
 * `using` is only available there.
 */
private fun AnimatedContentTransitionScope<*>.iconSwap(motion: MotionScheme): ContentTransform =
    (scaleIn(motion.fastSpatialSpec(), initialScale = ICON_SWAP_SCALE) + fadeIn(motion.fastEffectsSpec()))
        .togetherWith(scaleOut(motion.fastSpatialSpec(), targetScale = ICON_SWAP_SCALE) + fadeOut(motion.fastEffectsSpec()))
        .using(SizeTransform(clip = false))

/** What the composer reports; one stable instance per screen (R-PERF-9). */
@Immutable
internal class ComposerActions(
    val onSend: (text: String) -> Unit,
    /** The field's text as it changed: the typing indicator and the chat's stored draft follow it. */
    val onTextChanged: (text: String) -> Unit,
    val onRemoveAttachment: (key: String) -> Unit,
    /** A staged photo or video was tapped: the media editor opens on it. */
    val onOpenAttachment: (key: String) -> Unit,
    /** The user wants to record; the screen asks for the microphone permission first. */
    val onRecordRequested: () -> Unit,
    val onStopRecording: (send: Boolean) -> Unit,
    /** Attachment choices close the menu before opening their picker or sheet. */
    val onPickMedia: () -> Unit,
    val onTakePhoto: () -> Unit,
    val onPickDocuments: () -> Unit,
    val onPickAudio: () -> Unit,
    val onPickLocation: () -> Unit,
    val onPickSticker: () -> Unit,
    val onPickPoll: () -> Unit,
    /** Opens the attachment menu, or closes it when it is open. */
    val onToggleAttachMenu: () -> Unit,
    /** The field took or left focus: the keyboard is coming, or going away. */
    val onFieldFocusChanged: (isFocused: Boolean) -> Unit,
    /** Stops replying or editing. */
    val onCancelMode: () -> Unit,
)

@Composable
private fun AttachButton(isMenuOpen: Boolean, onClick: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    IconButton(onClick = onClick) {
        AnimatedContent(
            targetState = isMenuOpen,
            transitionSpec = { iconSwap(motion) },
            contentAlignment = Alignment.Center,
            label = "attachButton",
        ) { open ->
            Icon(
                painter = painterResource(if (open) MetoIcons.Close else MetoIcons.AttachFile),
                contentDescription = stringResource(
                    if (open) Res.string.chat_attach_close else Res.string.chat_action_attach,
                ),
            )
        }
    }
}

/** The message being replied to or edited, above the field, with a button that cancels it. */
@Composable
private fun ComposerModeBar(mode: ComposerModeUi, peerName: String, onCancel: () -> Unit) {
    // Keeps showing the last quote while the bar collapses (plain holder: not state, no recomposition).
    val lastMode = remember { arrayOfNulls<ComposerModeUi>(1) }
    if (mode != ComposerModeUi.Compose) lastMode[0] = mode
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = mode != ComposerModeUi.Compose,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
    ) {
        val shownMode = lastMode[0] ?: return@AnimatedVisibility
        // Replying to another message (or switching to editing) slides the new quote in.
        AnimatedContent(
            targetState = shownMode,
            contentKey = { it.quoteKey() },
            transitionSpec = {
                (slideInVertically(motion.defaultSpatialSpec()) { height -> height / 2 } + fadeIn(motion.defaultEffectsSpec()))
                    .togetherWith(fadeOut(motion.fastEffectsSpec()))
                    .using(SizeTransform(clip = false))
            },
            label = "composerMode",
        ) { current ->
            ComposerModeRow(mode = current, peerName = peerName, onCancel = onCancel)
        }
    }
}

private fun ComposerModeUi.quoteKey(): String = when (this) {
    is ComposerModeUi.Replying -> "reply:${reply.messageId}"
    is ComposerModeUi.Editing -> "edit:$messageId"
    ComposerModeUi.Compose -> "compose"
}

@Composable
private fun ComposerModeRow(mode: ComposerModeUi, peerName: String, onCancel: () -> Unit) {
    val (quote, title) = when (mode) {
        is ComposerModeUi.Replying -> mode.reply to stringResource(
            Res.string.chat_composer_replying_to,
            if (mode.reply.isFromMe) stringResource(Res.string.chat_reply_you) else peerName,
        )
        is ComposerModeUi.Editing -> mode.original to stringResource(Res.string.chat_composer_editing)
        ComposerModeUi.Compose -> return
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = MetoSpacing.md, end = MetoSpacing.xs, top = MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReplyQuote(
            reply = quote,
            peerName = peerName,
            accent = MaterialTheme.colorScheme.primary,
            container = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = title,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onCancel) {
            Icon(painter = painterResource(MetoIcons.Close), contentDescription = stringResource(Res.string.chat_composer_cancel))
        }
    }
}
