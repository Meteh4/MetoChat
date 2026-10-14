package com.metoly.metochat.feature.chat.impl.ui.poll

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoGlassToggle
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_add_option
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_multiple
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_multiple_description
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_option_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_question_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_remove_option
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_send
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_title
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val RemoveButtonSize = 48.dp

/**
 * Composes a poll: its question, 2..10 options and whether several answers are allowed. Sending
 * needs a question and distinct, non-blank options; [onSend] gets the trimmed texts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreatePollSheet(
    onSend: (question: String, options: List<String>, multiple: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var question by rememberSaveable { mutableStateOf("") }
    val options = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        mutableStateListOf("", "")
    }
    var multiple by rememberSaveable { mutableStateOf(false) }
    val trimmedOptions = options.map { it.trim() }
    val canSend = question.isNotBlank() &&
        question.trim().length <= MessageLimits.MAX_POLL_QUESTION_LENGTH &&
        trimmedOptions.size in MessageLimits.MIN_POLL_OPTIONS..MessageLimits.MAX_POLL_OPTIONS &&
        trimmedOptions.all { it.isNotEmpty() && it.length <= MessageLimits.MAX_POLL_OPTION_LENGTH } &&
        trimmedOptions.distinct().size == trimmedOptions.size

    MetoGlassModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg)
                .padding(bottom = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Text(text = stringResource(Res.string.chat_poll_title), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = question,
                onValueChange = { question = it },
                label = { Text(stringResource(Res.string.chat_poll_question_hint)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = MAX_QUESTION_LINES,
            )
            options.forEachIndexed { index, text ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { options[index] = it },
                        label = { Text(stringResource(Res.string.chat_poll_option_hint, index + 1)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (options.size > MessageLimits.MIN_POLL_OPTIONS) {
                        IconButton(
                            onClick = { options.removeAt(index) },
                            modifier = Modifier.width(RemoveButtonSize),
                        ) {
                            Icon(
                                painter = painterResource(MetoIcons.Close),
                                contentDescription = stringResource(Res.string.chat_poll_remove_option),
                            )
                        }
                    }
                }
            }
            if (options.size < MessageLimits.MAX_POLL_OPTIONS) {
                TextButton(onClick = { options.add("") }) {
                    Icon(painter = painterResource(MetoIcons.Add), contentDescription = null)
                    Spacer(modifier = Modifier.width(MetoSpacing.xs))
                    Text(text = stringResource(Res.string.chat_poll_add_option))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(Res.string.chat_poll_multiple), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(Res.string.chat_poll_multiple_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                MetoGlassToggle(checked = multiple, onCheckedChange = { multiple = it })
            }
            Button(
                onClick = { onSend(question.trim(), trimmedOptions, multiple) },
                enabled = canSend,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(Res.string.chat_poll_send))
            }
        }
    }
}

private const val MAX_QUESTION_LINES = 3
