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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.component.MetoMessageField
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.feature.chat.impl.platform.sendsOnEnterKey
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_attach
import com.metoly.metochat.feature.chat.impl.resources.chat_action_mention
import com.metoly.metochat.feature.chat.impl.resources.chat_action_record
import com.metoly.metochat.feature.chat.impl.resources.chat_action_save_edit
import com.metoly.metochat.feature.chat.impl.resources.chat_action_send
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_close
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_editing
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_editing_offline
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_replying_to
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_video_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_input_caption_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_input_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_mention_close
import com.metoly.metochat.feature.chat.impl.resources.chat_recording_send
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_you
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ReplyQuote
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerLinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidateUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.StringResource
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
 * - In a group, typing `@` (or tapping the `@` button) lists the other members above the field
 *   ([MentionSuggestions]); picking one writes its name into the text, and that text is what the
 *   sent message mentions (ADR 0040) — the composer keeps no hidden selection to drift from it.
 */
@Composable
internal fun ChatComposer(
    state: TextFieldState,
    attachments: ImmutableList<StagedAttachmentUi>,
    videoPreviews: ImmutableList<VideoPreviewUi>,
    canRecordVoice: Boolean,
    hasUnsendableVideo: Boolean = false,
    recording: () -> RecordingUi?,
    mode: ComposerModeUi,
    peerName: String,
    mentionCandidates: ImmutableList<MentionCandidateUi>,
    isAttachMenuOpen: Boolean,
    pickers: AttachmentPickers,
    focusRequester: FocusRequester,
    actions: ComposerActions,
    isOffline: Boolean = false,
    composerLinkPreview: ComposerLinkPreviewUi? = null,
    /** Whether the attachment picker offers polls in this conversation. */
    canPoll: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotBlank() } }
    val isRecording by remember(recording) { derivedStateOf { recording() != null } }
    val currentOnTextChanged by rememberUpdatedState(actions.onTextChanged)
    val editing = mode as? ComposerModeUi.Editing
    val haptics = rememberMetoHaptics()

    // What is being typed after the `@` (null when nothing is), which member is highlighted, and
    // the fragment the user closed with Escape so it does not reopen by itself.
    var mention by remember(state) { mutableStateOf<MentionDraft?>(null) }
    var highlightedIndex by remember(state) { mutableIntStateOf(0) }
    var dismissedQuery by remember(state) { mutableStateOf<String?>(null) }
    var isFieldFocused by remember(state) { mutableStateOf(false) }

    LaunchedEffect(state, mentionCandidates) {
        snapshotFlow { Triple(state.text.toString(), state.selection.start, state.selection.end) }
            .distinctUntilChanged()
            .collect { (text, start, end) ->
                val collapsed = start == end
                val draft = if (collapsed) mentionDraftAt(text, start, mentionCandidates, dismissedQuery) else null
                if (draft?.query != mention?.query) highlightedIndex = 0
                mention = draft
            }
    }

    val pickMention: (MentionCandidateUi) -> Unit = { member ->
        val draft = mention
        if (draft != null) {
            val token = member.token()
            val end = state.selection.start
            state.edit {
                replace(draft.start, end, token)
                val cursor = draft.start + token.length
                // Leave the cursor after what was just written, ready for the next word.
                if (cursor >= length) placeCursorAfterCharAt(length - 1) else placeCursorBeforeCharAt(cursor)
            }
            haptics.selectionChanged()
            dismissedQuery = null
            mention = null
        }
    }

    /** Writes an `@` where the cursor is, which is what opens the list in the first place. */
    val startMention: () -> Unit = {
        val start = state.selection.min
        val end = state.selection.max
        state.edit { replace(start, end, "@") }
        dismissedQuery = null
        mention = mentionDraftAt(state.text.toString(), state.selection.start, mentionCandidates)
        // Tapping the button must not take the keyboard with it: the field keeps the caret.
        focusRequester.requestFocus()
    }

    LaunchedEffect(state) {
        // Every edit counts (typing heartbeat and the draft), not only blank/non-blank switches.
        snapshotFlow { state.text.toString() }
            .distinctUntilChanged()
            .drop(1)
            .collect { text -> currentOnTextChanged(text) }
    }

    // An emptied caption is a valid edit (it removes the caption); saving an edit is online-only (ADR 0005).
    val canSend = canSendFromComposer(
        hasText = hasText,
        hasAttachments = attachments.isNotEmpty(),
        editing = editing,
        isOffline = isOffline,
        hasUnsendableVideo = hasUnsendableVideo,
    )
    val send = {
        // An unverified E2EE chat opens the safety-number dialog instead of accepting the send.
        // Keep the text until the person verifies and explicitly presses Send again.
        if (actions.onSend(state.text.toString())) state.clearText()
    }

    val motion = MaterialTheme.motionScheme
    // The one rule for "the picker is on screen": the field has the caret, no recording or attach
    // menu is in the way, and this is a plain text send (a caption and an edit mention nobody).
    val isMentionListVisible = mention != null && isFieldFocused && !isRecording && !isAttachMenuOpen &&
        editing == null && attachments.isEmpty()
    Column(
        modifier = modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
    ) {
        // Keeps the last list while it collapses, so the rows do not vanish mid-animation.
        val lastMention = remember { arrayOfNulls<MentionDraft>(1) }
        if (mention != null) lastMention[0] = mention
        AnimatedVisibility(
            visible = isMentionListVisible,
            enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
        ) {
            lastMention[0]?.let { shown ->
                MentionSuggestions(
                    draft = shown,
                    highlightedIndex = highlightedIndex,
                    onPick = pickMention,
                )
            }
        }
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
                            canPoll = canPoll,
                        )
                    }
                    ComposerModeBar(
                        mode = if (isRecording) ComposerModeUi.Compose else mode,
                        peerName = peerName,
                        isOffline = isOffline,
                        onCancel = actions.onCancelMode,
                    )
                    ComposerLinkPreviewBar(
                        preview = composerLinkPreview?.takeIf { !isRecording && editing == null && attachments.isEmpty() },
                        onDismiss = actions.onDismissLinkPreview,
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
                    AnimatedVisibility(
                        visible = hasUnsendableVideo && !isRecording && editing == null,
                        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                        exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
                    ) {
                        Text(
                            text = stringResource(Res.string.chat_composer_video_too_large),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = MetoSpacing.md, end = MetoSpacing.md, top = MetoSpacing.xs)
                                .semantics { liveRegion = LiveRegionMode.Polite },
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
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (mentionCandidates.isNotEmpty() && attachments.isEmpty()) {
                            MentionButton(
                                isListOpen = isMentionListVisible,
                                onClick = {
                                    val open = mention
                                    if (open != null) {
                                        // The same button closes it, and the fragment stays closed
                                        // until the text around it changes (like Escape).
                                        dismissedQuery = open.query
                                        mention = null
                                    } else {
                                        startMention()
                                    }
                                },
                            )
                        }
                        AttachButton(isMenuOpen = isAttachMenuOpen, onClick = actions.onToggleAttachMenu)
                    }
                }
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
                    isOfflineEdit = editing != null && isOffline,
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
            // The chat's way out is the round button in the slot above the composer
            // (composerFloatingAction), not one inside the pill.
            hideKeyboardButton = false,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { focus ->
                    isFieldFocused = focus.isFocused || focus.hasFocus
                    actions.onFieldFocusChanged(isFieldFocused)
                }
                // Desktop: Enter sends, Shift+Enter is a new line (the field gets only the latter).
                .onPreviewKeyEvent { event ->
                    val list = if (isMentionListVisible) mention else null
                    if (list != null && event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionDown, Key.DirectionUp -> {
                                val count = list.matches.size
                                if (count == 0) return@onPreviewKeyEvent true
                                val step = if (event.key == Key.DirectionDown) 1 else -1
                                highlightedIndex = (highlightedIndex + step).mod(count)
                                return@onPreviewKeyEvent true
                            }
                            Key.Escape -> {
                                dismissedQuery = list.query
                                mention = null
                                return@onPreviewKeyEvent true
                            }
                            Key.Enter, Key.NumPadEnter -> {
                                // The list may have shrunk since the highlight moved (a member left).
                                val picked = list.matches.getOrNull(highlightedIndex) ?: list.matches.firstOrNull()
                                if (picked != null) pickMention(picked)
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                    val isPlainEnter = (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed
                    if (!sendsOnEnterKey || !isPlainEnter || isRecording) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown && canSend) send()
                    true
                },
        )
    }
}

/** Send, record or save, inside the field's end cap; the new icon pops in as the old one shrinks away. */
@Composable
private fun ComposerButton(
    icon: ComposerIcon,
    isRecording: Boolean,
    isOfflineEdit: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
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
                        current == ComposerIcon.Save -> composerSaveDescriptionRes(isOfflineEdit)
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
    /** `false` when verification is required; the text must stay in the field. */
    val onSend: (text: String) -> Boolean,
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
    /** Dismisses the live link preview above the composer for the current URL. */
    val onDismissLinkPreview: () -> Unit = {},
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

/** The `@` button: opens the member list, or closes it when it is open. */
@Composable
private fun MentionButton(isListOpen: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            painter = painterResource(MetoIcons.AlternateEmail),
            contentDescription = stringResource(
                if (isListOpen) Res.string.chat_mention_close else Res.string.chat_action_mention,
            ),
            tint = if (isListOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The message being replied to or edited, above the field, with a button that cancels it. */
@Composable
private fun ComposerModeBar(mode: ComposerModeUi, peerName: String, isOffline: Boolean, onCancel: () -> Unit) {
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
            ComposerModeRow(mode = current, peerName = peerName, isOffline = isOffline, onCancel = onCancel)
        }
    }
}

private fun ComposerModeUi.quoteKey(): String = when (this) {
    is ComposerModeUi.Replying -> "reply:${reply.messageId}"
    is ComposerModeUi.Editing -> "edit:$messageId"
    ComposerModeUi.Compose -> "compose"
}

@Composable
private fun ComposerModeRow(mode: ComposerModeUi, peerName: String, isOffline: Boolean, onCancel: () -> Unit) {
    val (quote, title) = when (mode) {
        is ComposerModeUi.Replying -> mode.reply to stringResource(
            Res.string.chat_composer_replying_to,
            if (mode.reply.isFromMe) stringResource(Res.string.chat_reply_you) else peerName,
        )
        is ComposerModeUi.Editing -> mode.original to stringResource(composerEditTitleRes(isOffline))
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

/**
 * Whether the composer's primary action (Send / Save) and Desktop `Enter` key may submit.
 *
 * New messages and replies are queued in the outbox while offline (`R-OFF-5`), whereas saving an
 * edit to an existing message is online-only (`R-OFF-10`, ADR 0005 §6).
 */
internal fun canSendFromComposer(
    hasText: Boolean,
    hasAttachments: Boolean,
    editing: ComposerModeUi.Editing?,
    isOffline: Boolean,
    hasUnsendableVideo: Boolean = false,
): Boolean =
    (hasText || hasAttachments || editing?.isCaption == true) &&
        (editing == null || !isOffline) &&
        // A video that is known to be too large is not sent into a failure (ADR 0044 §4).
        !hasUnsendableVideo

internal fun composerEditTitleRes(isOffline: Boolean): StringResource =
    if (isOffline) Res.string.chat_composer_editing_offline else Res.string.chat_composer_editing

internal fun composerSaveDescriptionRes(isOfflineEdit: Boolean): StringResource =
    if (isOfflineEdit) Res.string.chat_composer_editing_offline else Res.string.chat_action_save_edit
