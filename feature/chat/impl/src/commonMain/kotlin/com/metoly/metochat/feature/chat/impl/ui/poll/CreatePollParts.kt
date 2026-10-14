package com.metoly.metochat.feature.chat.impl.ui.poll

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.metoly.metochat.core.designsystem.component.MetoGlassToggle
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_add_option
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_add_option_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_counter
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_discard_body
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_discard_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_discard_keep
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_discard_title
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_multiple
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_multiple_description
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_option_duplicate
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_option_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_question_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_remove_option
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val QUESTION_MIN_LINES = 1
private const val QUESTION_MAX_LINES = 3
private val QuestionInputTransformation: InputTransformation =
    InputTransformation.maxLength(MessageLimits.MAX_POLL_QUESTION_LENGTH)
private val OptionInputTransformation: InputTransformation =
    InputTransformation.maxLength(MessageLimits.MAX_POLL_OPTION_LENGTH)

/** The sheet's title and what it is for under it, as every glass sheet of the app opens. */
@Composable
internal fun PollSheetHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The question: a growing field with its character counter, capped at the server's limit. */
@Composable
internal fun PollQuestionField(draft: PollDraft) {
    MetoTextField(
        state = draft.question,
        label = stringResource(Res.string.chat_poll_question_hint),
        supportingText = stringResource(
            Res.string.chat_poll_counter,
            draft.question.text.length,
            MessageLimits.MAX_POLL_QUESTION_LENGTH,
        ),
        leadingIcon = MetoIcons.Poll,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Next,
        ),
        inputTransformation = QuestionInputTransformation,
        lineLimits = TextFieldLineLimits.MultiLine(
            minHeightInLines = QUESTION_MIN_LINES,
            maxHeightInLines = QUESTION_MAX_LINES,
        ),
    )
}

/**
 * One answer. The keyboard's Next moves on to the next answer and, from the last one, adds a new
 * answer (or closes the keyboard at the limit); an answer typed twice says so under the later one.
 *
 * @param canRemove the poll keeps at least its minimum of answers: below that there is no remove button.
 */
@Composable
internal fun PollOptionField(
    option: PollOptionDraft,
    index: Int,
    isLast: Boolean,
    isRepeated: Boolean,
    canRemove: Boolean,
    canAddAnother: Boolean,
    onAddAnother: () -> Unit,
    onRemove: () -> Unit,
) {
    LaunchedEffect(option.wantsFocus) {
        if (option.wantsFocus) {
            option.focus.requestFocus()
            option.wantsFocus = false
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val removeDescription = stringResource(Res.string.chat_poll_remove_option)
    val lastAction: KeyboardActionHandler? = if (isLast) {
        KeyboardActionHandler { if (canAddAnother) onAddAnother() else keyboard?.hide() }
    } else {
        null
    }
    MetoTextField(
        state = option.text,
        label = stringResource(Res.string.chat_poll_option_hint, index + 1),
        modifier = Modifier.focusRequester(option.focus),
        errorText = if (isRepeated) stringResource(Res.string.chat_poll_option_duplicate) else null,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = if (isLast && !canAddAnother) ImeAction.Done else ImeAction.Next,
        ),
        onKeyboardAction = lastAction,
        inputTransformation = OptionInputTransformation,
        trailingIcon = if (canRemove) {
            {
                IconButton(onClick = onRemove) {
                    Icon(painter = painterResource(MetoIcons.Close), contentDescription = removeDescription)
                }
            }
        } else {
            null
        },
    )
}

/** Adds an answer: a tile under the answers that goes away at the limit. */
@Composable
internal fun AddOptionTile(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
    ) {
        MetoSettingTile(
            title = stringResource(Res.string.chat_poll_add_option),
            onClick = onClick,
            icon = MetoIcons.Add,
            tint = MetoAttachmentColors.Poll,
            supportingText = stringResource(Res.string.chat_poll_add_option_hint, MessageLimits.MAX_POLL_OPTIONS),
        )
    }
}

/** Whether voters may pick several answers: a tile that switches, like the notification tiles. */
@Composable
internal fun PollMultipleTile(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    MetoSettingTile(
        title = stringResource(Res.string.chat_poll_multiple),
        modifier = modifier,
        onClick = { onCheckedChange(!checked) },
        icon = MetoIcons.DoneAll,
        tint = MetoAttachmentColors.Poll,
        supportingText = stringResource(Res.string.chat_poll_multiple_description),
        trailing = { MetoGlassToggle(checked = checked, onCheckedChange = onCheckedChange) },
    )
}

/** Asks before a typed poll is thrown away (R-FB-7); keeping it is the safe default. */
@Composable
internal fun DiscardPollDialog(onKeepEditing: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.chat_poll_discard_title)) },
        text = { Text(stringResource(Res.string.chat_poll_discard_body)) },
        confirmButton = {
            TextButton(
                onClick = onDiscard,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.chat_poll_discard_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) { Text(stringResource(Res.string.chat_poll_discard_keep)) }
        },
    )
}
