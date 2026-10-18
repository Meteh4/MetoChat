@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_percentage
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_votes
import com.metoly.metochat.feature.chat.impl.ui.model.PollOptionUi
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val PollOptionShape = RoundedCornerShape(MetoSpacing.lg)
private val PollOptionBorderWidth = MetoSpacing.xxs / 2f
private const val OUTLINE_ALPHA = 0.42f
private const val SELECTED_OUTLINE_ALPHA = 0.62f
private const val SELECTED_FILL_ALPHA = 0.09f
private const val LEADING_BAR_ALPHA = 0.72f
private const val OTHER_BAR_ALPHA = 0.38f
private const val TRACK_ALPHA = 0.2f
private const val PRESSED_SCALE = 0.98f

/**
 * One answer of a poll: its mark, text and — once anybody voted — its share, which grows and
 * shrinks with the counts (R-MOT-1), with the option's colours following its selection. A press
 * shrinks the row like a tile; the choice itself is reported by [onClick] (the caller decides what
 * the tap means for a single- or multiple-choice poll).
 *
 * @param isLeading the option with the most votes, drawn with a stronger bar.
 * @param isBusy the user's vote on this option is still on its way to the server.
 */
@Composable
internal fun PollOptionRow(
    option: PollOptionUi,
    multiple: Boolean,
    totalVotes: Int,
    isLeading: Boolean,
    enabled: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val hasResults = totalVotes > 0
    val share = if (hasResults) (option.votes.toFloat() / totalVotes).coerceIn(0f, 1f) else 0f
    val animatedShare = animateFloatAsState(share, motion.slowSpatialSpec(), label = "pollOptionShare")
    val palette = animatePollOptionColors(selected = option.selected, isLeading = isLeading)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale = animateFloatAsState(
        targetValue = if (isPressed && enabled) PRESSED_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "pollOptionPress",
    )

    Column(
        modifier = pollOptionSurface(palette, pressScale)
            .toggleable(
                value = option.selected,
                enabled = enabled,
                role = if (multiple) Role.Checkbox else Role.RadioButton,
                interactionSource = interactionSource,
                // No Material indication: the press is the shrink of the surface, as on every tile.
                indication = null,
                onValueChange = { onClick() },
            )
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PollChoiceIndicator(
                selected = option.selected,
                multiple = multiple,
                enabled = enabled,
                isBusy = isBusy,
            )
            Text(
                text = option.text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (option.selected) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.onSurface,
                modifier = Modifier.weight(1f).padding(start = MetoSpacing.xs),
            )
            AnimatedVisibility(
                visible = hasResults,
                enter = expandHorizontally(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkHorizontally(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
            ) {
                PollOptionResults(
                    votes = option.votes,
                    percentage = (share * 100).roundToInt(),
                    emphasized = option.selected || isLeading,
                )
            }
        }
        AnimatedVisibility(
            visible = hasResults,
            enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
        ) {
            PollShareBar(
                share = { animatedShare.value },
                color = palette.bar,
                trackColor = colors.outlineVariant.copy(alpha = TRACK_ALPHA),
                modifier = Modifier.padding(start = MetoSpacing.checkboxSize + MetoSpacing.xs),
            )
        }
    }
}

/** The colours of one option as they animate towards its selection and lead (R-MOT-2). */
@Immutable
private class PollOptionColors(val outline: State<Color>, val fill: State<Color>, val bar: State<Color>)

@Composable
private fun animatePollOptionColors(selected: Boolean, isLeading: Boolean): PollOptionColors {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val outline = animateColorAsState(
        targetValue = if (selected) {
            colors.primary.copy(alpha = SELECTED_OUTLINE_ALPHA)
        } else {
            colors.outlineVariant.copy(alpha = OUTLINE_ALPHA)
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "pollOptionOutline",
    )
    val fill = animateColorAsState(
        targetValue = if (selected) colors.primary.copy(alpha = SELECTED_FILL_ALPHA) else colors.surface,
        animationSpec = motion.defaultEffectsSpec(),
        label = "pollOptionFill",
    )
    val bar = animateColorAsState(
        targetValue = when {
            selected -> colors.primary
            isLeading -> colors.primary.copy(alpha = LEADING_BAR_ALPHA)
            else -> colors.primary.copy(alpha = OTHER_BAR_ALPHA)
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "pollOptionBar",
    )
    return remember { PollOptionColors(outline, fill, bar) }
}

/**
 * The rounded surface of an option with its fill and hairline outline; the animated colours and
 * the press scale are read in the draw / layer phases only (R-MOT-4).
 */
private fun pollOptionSurface(palette: PollOptionColors, pressScale: State<Float>): Modifier = Modifier
    .fillMaxWidth()
    .graphicsLayer {
        scaleX = pressScale.value
        scaleY = pressScale.value
    }
    .heightIn(min = MetoSpacing.buttonHeight)
    .clip(PollOptionShape)
    .drawBehind {
        drawRect(palette.fill.value)
        val stroke = PollOptionBorderWidth.toPx()
        drawRoundRect(
            color = palette.outline.value,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(MetoSpacing.lg.toPx() - stroke / 2f),
            style = Stroke(stroke),
        )
    }

/** The percentage over the vote count, both sliding up or down as they change (R-MOT-2). */
@Composable
private fun PollOptionResults(votes: Int, percentage: Int, emphasized: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.End) {
        PollCount(value = percentage) { shown ->
            Text(
                text = stringResource(Res.string.chat_poll_percentage, shown),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (emphasized) FontWeight.Bold else FontWeight.SemiBold,
                color = if (emphasized) colors.primary else colors.onSurfaceVariant,
                textAlign = TextAlign.End,
            )
        }
        PollCount(value = votes) { shown ->
            Text(
                text = pluralStringResource(Res.plurals.chat_poll_votes, shown, shown),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.End,
            )
        }
    }
}
