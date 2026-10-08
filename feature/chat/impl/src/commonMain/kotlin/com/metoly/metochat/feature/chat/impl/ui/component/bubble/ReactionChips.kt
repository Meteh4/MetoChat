package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_remove_reaction
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_count
import com.metoly.metochat.feature.chat.impl.ui.model.ReactionUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

private val ChipBorder = 1.5.dp

/**
 * Reactions under a bubble, one chip per emoji with its count. The user's own reaction is
 * outlined; tapping a chip gives that reaction, or takes it back when it is the user's.
 */
@Composable
internal fun ReactionChips(
    reactions: ImmutableList<ReactionUi>,
    enabled: Boolean,
    onToggle: (emoji: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
        reactions.forEach { reaction ->
            val description = stringResource(
                if (reaction.isMine) Res.string.chat_actions_remove_reaction else Res.string.chat_actions_react,
                reaction.emoji,
            )
            Surface(
                onClick = { onToggle(reaction.emoji) },
                enabled = enabled,
                shape = CircleShape,
                color = if (reaction.isMine) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                // Separates the chip from the bubble it overlaps.
                border = BorderStroke(
                    ChipBorder,
                    if (reaction.isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                ),
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (reaction.count > 1) {
                            stringResource(Res.string.chat_reaction_count, reaction.emoji, reaction.count)
                        } else {
                            reaction.emoji
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}
