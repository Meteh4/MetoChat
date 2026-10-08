package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoMessageField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_attach
import com.metoly.metochat.feature.chat.impl.resources.chat_action_record
import com.metoly.metochat.feature.chat.impl.resources.chat_action_send
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_camera
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_document
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_location
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_media
import com.metoly.metochat.feature.chat.impl.resources.chat_input_caption_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_input_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_recording_send
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val MessageInputTransformation: InputTransformation = InputTransformation.maxLength(MessageValidator.MAX_LENGTH)

/**
 * Message field, attachments and the send / record button.
 *
 * - The text stays in [state] (R-PERF-10): typing recomposes only this composable, and
 *   [onHasTextChanged] reports edits (for the typing indicator) without putting the text into the
 *   ViewModel state.
 * - Picked files show above the field; the text becomes their caption.
 * - With an empty field and nothing attached, the button records a voice message
 *   ([onRecordRequested]); while recording, the field turns into a [RecordingBar] and the button
 *   sends the recording.
 */
@Composable
internal fun ChatComposer(
    state: TextFieldState,
    attachments: ImmutableList<StagedAttachmentUi>,
    canRecordVoice: Boolean,
    recording: () -> RecordingUi?,
    pickers: AttachmentPickers,
    actions: ComposerActions,
    modifier: Modifier = Modifier,
) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotBlank() } }
    val isRecording by remember(recording) { derivedStateOf { recording() != null } }
    val currentOnHasTextChanged by rememberUpdatedState(actions.onHasTextChanged)

    LaunchedEffect(state) {
        // Every edit counts (typing heartbeat), not only blank/non-blank switches.
        snapshotFlow { state.text.toString() }
            .distinctUntilChanged()
            .drop(1)
            .collect { text -> currentOnHasTextChanged(text.isNotBlank()) }
    }

    Column(modifier = modifier) {
        AnimatedVisibility(
            visible = attachments.isNotEmpty() && !isRecording,
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            StagedAttachments(
                attachments = attachments,
                onRemove = actions.onRemoveAttachment,
                modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.sm),
            )
        }
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (isRecording) {
                RecordingBar(
                    recording = recording,
                    onCancel = { actions.onStopRecording(false) },
                    modifier = Modifier.weight(1f),
                )
            } else {
                MetoMessageField(
                    state = state,
                    placeholder = stringResource(
                        if (attachments.isEmpty()) Res.string.chat_input_placeholder else Res.string.chat_input_caption_placeholder,
                    ),
                    inputTransformation = MessageInputTransformation,
                    trailingIcon = { AttachMenu(pickers = pickers, onPickLocation = actions.onPickLocation) },
                    modifier = Modifier.weight(1f),
                )
            }
            val showMic = canRecordVoice && !hasText && attachments.isEmpty() && !isRecording
            FilledIconButton(
                onClick = {
                    when {
                        isRecording -> actions.onStopRecording(true)
                        showMic -> actions.onRecordRequested()
                        else -> {
                            actions.onSend(state.text.toString())
                            state.clearText()
                        }
                    }
                },
                enabled = isRecording || showMic || hasText || attachments.isNotEmpty(),
                // Centers the 40dp button on the 56dp single-line field while the field grows upwards.
                modifier = Modifier.padding(bottom = MetoSpacing.sm),
            ) {
                Crossfade(targetState = showMic, label = "composerButton") { mic ->
                    Icon(
                        painter = painterResource(if (mic) MetoIcons.Mic else MetoIcons.Send),
                        contentDescription = stringResource(
                            when {
                                mic -> Res.string.chat_action_record
                                isRecording -> Res.string.chat_recording_send
                                else -> Res.string.chat_action_send
                            },
                        ),
                    )
                }
            }
        }
    }
}

/** What the composer reports; one stable instance per screen (R-PERF-9). */
@Immutable
internal class ComposerActions(
    val onSend: (text: String) -> Unit,
    val onHasTextChanged: (hasText: Boolean) -> Unit,
    val onRemoveAttachment: (key: String) -> Unit,
    val onPickLocation: () -> Unit,
    /** The user wants to record; the screen asks for the microphone permission first. */
    val onRecordRequested: () -> Unit,
    val onStopRecording: (send: Boolean) -> Unit,
)

@Composable
private fun AttachMenu(pickers: AttachmentPickers, onPickLocation: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isOpen = true }) {
            Icon(painter = painterResource(MetoIcons.AttachFile), contentDescription = stringResource(Res.string.chat_action_attach))
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            val choose = { action: () -> Unit ->
                isOpen = false
                action()
            }
            AttachMenuItem(MetoIcons.Image, Res.string.chat_attach_media) { choose(pickers.pickMedia) }
            pickers.takePhoto?.let { takePhoto ->
                AttachMenuItem(MetoIcons.PhotoCamera, Res.string.chat_attach_camera) { choose(takePhoto) }
            }
            AttachMenuItem(MetoIcons.Description, Res.string.chat_attach_document) { choose(pickers.pickDocuments) }
            AttachMenuItem(MetoIcons.LocationOn, Res.string.chat_attach_location) { choose(onPickLocation) }
        }
    }
}

@Composable
private fun AttachMenuItem(icon: DrawableResource, label: StringResource, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(painter = painterResource(icon), contentDescription = null) },
        onClick = onClick,
    )
}
