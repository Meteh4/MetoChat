package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_multiple_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_percentage
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_single_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_title
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_votes
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollOptionUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollUi
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val PollWidth = MetoSpacing.messageMediaWidth
private val PollCardShape = RoundedCornerShape(MetoSpacing.xl)
private val PollOptionShape = RoundedCornerShape(MetoSpacing.lg)
private val PollCheckboxShape = RoundedCornerShape(MetoSpacing.xxs)
private val PollCardPadding = MetoSpacing.md + MetoSpacing.xxs
private val PollIndicatorSize = MetoSpacing.lg + MetoSpacing.xs
private val PollBorderWidth = MetoSpacing.xxs / 2f
private const val POLL_CARD_OUTLINE_ALPHA = 0.3f
private const val POLL_OPTION_OUTLINE_ALPHA = 0.42f
private const val POLL_SELECTED_FILL_ALPHA = 0.09f
private const val POLL_TRACK_ALPHA = 0.2f

/**
 * A compact poll card with clear selection, vote counts and results. A tap toggles an answer, or
 * replaces it for a single-choice poll; polls that have not been sent cannot be voted on yet.
 * [interactive] is false while the surrounding message list is selecting messages.
 */
@Composable
internal fun PollBody(
    message: MessageItemUi,
    poll: PollUi,
    contentColor: Color,
    interactive: Boolean = true,
    onVote: (List<String>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val totalVotes = poll.options.sumOf(PollOptionUi::votes)
    val enabled = message.messageId != null && interactive

    Column(
        modifier = Modifier.width(PollWidth).padding(horizontal = MetoSpacing.xxs, vertical = MetoSpacing.xxs),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PollCardShape)
                .background(colors.surfaceContainerLow)
                .border(
                    width = PollBorderWidth,
                    color = colors.outlineVariant.copy(alpha = POLL_CARD_OUTLINE_ALPHA),
                    shape = PollCardShape,
                )
                .padding(PollCardPadding),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.chat_poll_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.primary.copy(alpha = POLL_SELECTED_FILL_ALPHA))
                        .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = pluralStringResource(Res.plurals.chat_poll_votes, totalVotes, totalVotes),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Text(
                text = poll.question,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            Text(
                text = stringResource(
                    if (poll.multiple) Res.string.chat_poll_multiple_hint else Res.string.chat_poll_single_hint,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                poll.options.forEach { option ->
                    PollOptionRow(
                        option = option,
                        multiple = poll.multiple,
                        totalVotes = totalVotes,
                        enabled = enabled,
                        onClick = { onVote(poll.choiceAfterTap(option)) },
                    )
                }
            }
        }
        MessageMeta(
            time = message.time,
            status = message.status,
            isEdited = false,
            color = contentColor,
            modifier = Modifier.align(Alignment.End).padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            isStarred = message.isStarred,
        )
    }
}

@Composable
private fun PollOptionRow(
    option: PollOptionUi,
    multiple: Boolean,
    totalVotes: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val hasResults = totalVotes > 0
    val share = if (hasResults) (option.votes.toFloat() / totalVotes).coerceIn(0f, 1f) else 0f
    val percentage = (share * 100).roundToInt()
    val borderColor = if (option.selected) {
        colors.primary.copy(alpha = 0.62f)
    } else {
        colors.outlineVariant.copy(alpha = POLL_OPTION_OUTLINE_ALPHA)
    }
    val backgroundColor = if (option.selected) {
        colors.primary.copy(alpha = POLL_SELECTED_FILL_ALPHA)
    } else {
        colors.surface
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MetoSpacing.buttonHeight)
            .clip(PollOptionShape)
            .background(backgroundColor)
            .border(PollBorderWidth, borderColor, PollOptionShape)
            .toggleable(
                value = option.selected,
                enabled = enabled,
                role = if (multiple) Role.Checkbox else Role.RadioButton,
                onValueChange = { onClick() },
            )
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PollChoiceIndicator(selected = option.selected, multiple = multiple)
            Text(
                text = option.text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (option.selected) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.onSurface,
                modifier = Modifier.weight(1f).padding(start = MetoSpacing.xs),
            )
            if (hasResults) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(Res.string.chat_poll_percentage, percentage),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary,
                    )
                    Text(
                        text = pluralStringResource(Res.plurals.chat_poll_votes, option.votes, option.votes),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        if (hasResults) {
            LinearProgressIndicator(
                progress = { share },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = PollIndicatorSize + MetoSpacing.xs)
                    .height(MetoSpacing.xxs),
                color = if (option.selected) colors.primary else colors.primary.copy(alpha = 0.72f),
                trackColor = colors.outlineVariant.copy(alpha = POLL_TRACK_ALPHA),
            )
        }
    }
}

@Composable
private fun PollChoiceIndicator(selected: Boolean, multiple: Boolean) {
    val colors = MaterialTheme.colorScheme
    if (multiple) {
        Box(
            modifier = Modifier
                .size(PollIndicatorSize)
                .clip(PollCheckboxShape)
                .background(if (selected) colors.primary else Color.Transparent)
                .border(
                    width = MetoSpacing.xxs,
                    color = if (selected) colors.primary else colors.outline,
                    shape = PollCheckboxShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(MetoIcons.Check),
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(MetoSpacing.md),
                )
            }
        }
    } else {
        Box(
            modifier = Modifier.size(PollIndicatorSize).border(
                width = MetoSpacing.xxs,
                color = if (selected) colors.primary else colors.outline,
                shape = CircleShape,
            ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(MetoSpacing.sm)
                        .clip(CircleShape)
                        .background(colors.primary),
                )
            }
        }
    }
}

/** The choices after tapping [option]: several choices toggle, a single choice replaces (or withdraws). */
private fun PollUi.choiceAfterTap(option: PollOptionUi): List<String> {
    val chosen = options.filter(PollOptionUi::selected).map(PollOptionUi::id)
    return when {
        multiple -> if (option.id in chosen) chosen - option.id else chosen + option.id
        option.id in chosen -> emptyList()
        else -> listOf(option.id)
    }
}
