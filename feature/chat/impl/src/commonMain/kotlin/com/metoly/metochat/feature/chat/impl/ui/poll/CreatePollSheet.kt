@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.poll

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_counter
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_create_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_create_title
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_section_options
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_section_question
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_section_settings
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_send
import com.metoly.metochat.feature.chat.impl.ui.component.ChatSheetHeader
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Composes a poll in a glass sheet like the app's other forms: a header, the question, the
 * answers (2..10, added from a tile or the keyboard's Next, each removable past the minimum, a
 * repeated one flagged under itself), the choice mode as a switching tile and the primary Send.
 * Sending needs a question and distinct, non-blank answers; [onSend] gets the trimmed texts.
 *
 * Once something is typed, dragging the sheet away, tapping outside it or going back asks before
 * the poll is thrown away (R-FB-7); the draft itself survives configuration changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreatePollSheet(
    onSend: (question: String, options: List<String>, multiple: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val draft = rememberPollDraft()
    var isDiscardAsked by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            val mayHide = target != SheetValue.Hidden || !draft.hasContent
            if (!mayHide) isDiscardAsked = true
            mayHide
        },
    )
    val canSend by remember(draft) { derivedStateOf { draft.canSend } }
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val send = {
        dismissKeyboard()
        onSend(draft.question.text.toString().trim(), draft.trimmedOptions, draft.multiple)
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (draft.hasContent) isDiscardAsked = true else onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ChatSheetHeader(
                title = stringResource(Res.string.chat_poll_create_title),
                subtitle = stringResource(Res.string.chat_poll_create_subtitle),
            )
            MetoSectionCaption(title = stringResource(Res.string.chat_poll_section_question))
            PollQuestionField(draft)
            MetoSectionCaption(
                title = stringResource(Res.string.chat_poll_section_options),
                badge = stringResource(
                    Res.string.chat_poll_counter,
                    draft.options.size,
                    MessageLimits.MAX_POLL_OPTIONS,
                ),
            )
            PollOptionFields(draft)
            AddOptionTile(visible = draft.canAddOption, onClick = draft::addOption)
            MetoSectionCaption(title = stringResource(Res.string.chat_poll_section_settings))
            PollMultipleTile(checked = draft.multiple, onCheckedChange = { draft.multiple = it })
            MetoPrimaryButton(
                text = stringResource(Res.string.chat_poll_send),
                onClick = send,
                enabled = canSend,
                modifier = Modifier.padding(top = MetoSpacing.sm, bottom = MetoSpacing.lg),
            )
        }
    }

    if (isDiscardAsked) {
        DiscardPollDialog(
            onKeepEditing = {
                isDiscardAsked = false
                // Back hides the sheet before asking; bring it back under the keyboard-less form.
                scope.launch { if (!sheetState.isVisible) sheetState.show() }
            },
            onDiscard = {
                isDiscardAsked = false
                onDismiss()
            },
        )
    }
}

/** The answers in order, each field keeping its identity as others are added or removed. */
@Composable
private fun PollOptionFields(draft: PollDraft) {
    val motion = MaterialTheme.motionScheme
    val repeated by remember(draft) { derivedStateOf { draft.repeatedOptionIds } }
    Column(
        modifier = Modifier.fillMaxWidth().animateContentSize(motion.defaultSpatialSpec()),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        draft.options.forEachIndexed { index, option ->
            key(option.id) {
                PollOptionField(
                    option = option,
                    index = index,
                    isLast = index == draft.options.lastIndex,
                    isRepeated = option.id in repeated,
                    canRemove = draft.canRemoveOption,
                    canAddAnother = draft.canAddOption,
                    onAddAnother = draft::addOption,
                    onRemove = { draft.removeOption(option) },
                )
            }
        }
    }
}
