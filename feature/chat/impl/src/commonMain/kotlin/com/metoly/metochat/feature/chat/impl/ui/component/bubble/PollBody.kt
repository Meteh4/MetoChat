package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_multiple_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_single_hint
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollOptionUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollUi
import org.jetbrains.compose.resources.stringResource

private val PollWidth = 260.dp

/**
 * A poll: the question, its options with their share of the votes, and the time and state below.
 * A tap chooses an option (or withdraws the choice); a poll that is not stored yet cannot be voted on.
 */
@Composable
internal fun PollBody(
    message: MessageItemUi,
    poll: PollUi,
    contentColor: Color,
    onVote: (List<String>) -> Unit,
) {
    val total = poll.options.sumOf { it.votes }
    Column(
        modifier = Modifier.width(PollWidth).padding(horizontal = MetoSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Text(text = poll.question, style = MaterialTheme.typography.titleSmall, color = contentColor)
        Text(
            text = stringResource(if (poll.multiple) Res.string.chat_poll_multiple_hint else Res.string.chat_poll_single_hint),
            style = MaterialTheme.typography.labelMedium,
            color = contentColor.copy(alpha = HINT_ALPHA),
        )
        poll.options.forEach { option ->
            PollOptionRow(
                option = option,
                multiple = poll.multiple,
                share = if (total > 0) option.votes.toFloat() / total else 0f,
                contentColor = contentColor,
                enabled = message.messageId != null,
                onClick = { onVote(poll.choiceAfterTap(option)) },
            )
        }
        MessageMeta(
            time = message.time,
            status = message.status,
            isEdited = false,
            color = contentColor,
            modifier = Modifier.align(Alignment.End),
            isStarred = message.isStarred,
        )
    }
}

@Composable
private fun PollOptionRow(
    option: PollOptionUi,
    multiple: Boolean,
    share: Float,
    contentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(
                enabled = enabled,
                role = if (multiple) Role.Checkbox else Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = MetoSpacing.xxs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The row handles the tap: the controls only show the state.
            if (multiple) {
                Checkbox(checked = option.selected, onCheckedChange = null, enabled = enabled)
            } else {
                RadioButton(selected = option.selected, onClick = null, enabled = enabled)
            }
            Text(
                text = option.text,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
                modifier = Modifier.weight(1f).padding(start = MetoSpacing.xs),
            )
            Text(text = option.votes.toString(), style = MaterialTheme.typography.labelMedium, color = contentColor)
        }
        LinearProgressIndicator(
            progress = { share },
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.xs),
            color = contentColor,
            trackColor = contentColor.copy(alpha = TRACK_ALPHA),
        )
    }
}

/** The choices after tapping [option]: several choices toggle, a single choice replaces (or withdraws). */
private fun PollUi.choiceAfterTap(option: PollOptionUi): List<String> {
    val chosen = options.filter { it.selected }.map { it.id }
    return when {
        multiple -> if (option.id in chosen) chosen - option.id else chosen + option.id
        option.id in chosen -> emptyList()
        else -> listOf(option.id)
    }
}

private const val HINT_ALPHA = 0.7f
private const val TRACK_ALPHA = 0.2f
