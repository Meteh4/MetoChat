@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_multiple_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_single_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_title
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_votes
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_withdraw
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_results_unavailable
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollOptionUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val PollWidth = MetoSpacing.messageMediaWidth
private val PollCardShape = RoundedCornerShape(MetoSpacing.xl)
private val PollCardPadding = MetoSpacing.md + MetoSpacing.xxs
private val PollBorderWidth = MetoSpacing.xxs / 2f
private val PollBadgeIconSize = MetoSpacing.lg
private const val POLL_CARD_OUTLINE_ALPHA = 0.3f
private const val POLL_BADGE_FILL_ALPHA = 0.09f

/**
 * A compact poll card with clear selection, vote counts and results. A tap toggles an answer, or
 * replaces it for a single-choice poll, and shows at once: the view model stores the choice
 * before the server confirms it (R-MOT-1 animates the counts and bars from the old state). While
 * the confirmation is on its way ([isVoting]) the chosen marks turn into a ring after a moment.
 * Polls that have not been sent cannot be voted on yet; [interactive] is false while the
 * surrounding message list is selecting messages.
 */
@Composable
internal fun PollBody(
    message: MessageItemUi,
    poll: PollUi,
    contentColor: Color,
    votingPollIds: StateFlow<ImmutableList<String>>,
    interactive: Boolean = true,
    onVote: (ImmutableList<String>) -> Unit,
) {
    val messageId = message.messageId
    val isVoting = if (messageId != null) {
        val inFlightVotes by votingPollIds.collectAsStateWithLifecycle()
        messageId in inFlightVotes
    } else {
        false
    }
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val haptics = rememberMetoHaptics()
    val totalVotes = poll.options.sumOf { it.votes }
    val leadingVotes = poll.options.maxOfOrNull { it.votes } ?: 0
    val hasVoted = poll.options.any { it.selected }
    val enabled = message.messageId != null && interactive && poll.votesAvailable

    Column(
        modifier = Modifier.width(PollWidth).padding(horizontal = MetoSpacing.xxs, vertical = MetoSpacing.xxs),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PollCardShape)
                .background(colors.surfaceContainerLow)
                .border(PollBorderWidth, colors.outlineVariant.copy(alpha = POLL_CARD_OUTLINE_ALPHA), PollCardShape)
                .animateContentSize(motion.defaultSpatialSpec())
                .padding(PollCardPadding),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            PollHeader(totalVotes = totalVotes, available = poll.votesAvailable)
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
            if (!poll.votesAvailable) {
                Text(stringResource(Res.string.chat_poll_results_unavailable), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                poll.options.forEach { option ->
                    PollOptionRow(
                        option = option,
                        multiple = poll.multiple,
                        totalVotes = totalVotes,
                        isLeading = totalVotes > 0 && option.votes == leadingVotes,
                        enabled = enabled,
                        isBusy = isVoting && option.selected,
                        onClick = {
                            val choice = poll.choiceAfterTap(option)
                            haptics.toggled(option.id in choice)
                            onVote(choice)
                        },
                    )
                }
            }
            WithdrawVote(
                visible = hasVoted && enabled,
                onClick = {
                    haptics.toggled(false)
                    onVote(persistentListOf())
                },
                modifier = Modifier.align(Alignment.End),
            )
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

/** The "Poll" badge with the total of votes sliding as it changes (R-MOT-2). */
@Composable
private fun PollHeader(totalVotes: Int, available: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.primary.copy(alpha = POLL_BADGE_FILL_ALPHA))
                .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            Icon(
                painter = painterResource(MetoIcons.Poll),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(PollBadgeIconSize),
            )
            Text(
                text = stringResource(Res.string.chat_poll_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.primary,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (available) PollCount(value = totalVotes) { shown ->
            Text(
                text = pluralStringResource(Res.plurals.chat_poll_votes, shown, shown),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** Takes the user's vote back; offered only while they have one (it grows in and out). */
@Composable
private fun WithdrawVote(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
    ) {
        TextButton(onClick = onClick) {
            Text(text = stringResource(Res.string.chat_poll_withdraw), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The choices after tapping [option]: several choices toggle, a single choice replaces (or withdraws). */
internal fun PollUi.choiceAfterTap(option: PollOptionUi): ImmutableList<String> {
    if (!multiple) {
        return if (options.any { it.id == option.id && it.selected }) persistentListOf()
        else persistentListOf(option.id)
    }
    val choice = persistentListOf<String>().builder()
    var wasSelected = false
    options.forEach { current ->
        if (current.selected) {
            if (current.id == option.id) wasSelected = true else choice.add(current.id)
        }
    }
    if (!wasSelected) choice.add(option.id)
    return choice.build()
}
