@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_remove_reaction
import com.metoly.metochat.feature.chat.impl.ui.component.FLIGHT_HOLD_MILLIS
import com.metoly.metochat.feature.chat.impl.ui.component.LocalReactionFlights
import com.metoly.metochat.feature.chat.impl.ui.model.ReactionUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private val ChipBorder = MetoSpacing.xxs / 2f

/** A new chip grows from this scale, out of the edge it lands on. */
private const val CHIP_ENTER_SCALE = 0.55f

/** How far below its place a new chip starts, before it rises onto the row. */
private val ChipEnterRise = MetoSpacing.sm + MetoSpacing.xxs

/** Several chips given at once land one after another (R-MOT-5). */
private const val CHIP_STAGGER_MILLIS = 35L

/**
 * Reactions under a bubble, one chip per emoji with its count. The user's own reaction is
 * outlined; tapping a chip gives that reaction, or takes it back when it is the user's.
 *
 * Motion: a reaction given from the picker is carried here by a ghost chip, which crosses the
 * screen from the tapped emoji and settles on the slot this chip occupies — so the chip waits for
 * it, invisible, and then shows itself where the ghost left off (R-MOT-9). A reaction that arrives
 * any other way (a peer's, or one given before this screen was open) grows out of its own bottom
 * edge, the edge nearest the picker, instead of out of its centre in mid-air; several given at once
 * land 35 ms apart (R-MOT-5). Counts roll up or down and the own-reaction colors fade.
 */
@Composable
internal fun ReactionChips(
    reactions: ImmutableList<ReactionUi>,
    enabled: Boolean,
    onToggle: (emoji: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val initialEmojis = remember { reactions.mapTo(HashSet()) { it.emoji } }
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .animateContentSize(MaterialTheme.motionScheme.fastSpatialSpec()),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        var landed = 0
        reactions.forEach { reaction ->
            val popsIn = reaction.emoji !in initialEmojis
            // Chips that arrive together land in the order they are drawn, not all at once.
            val stagger = if (popsIn) landed++ * CHIP_STAGGER_MILLIS else 0L
            key(reaction.emoji) {
                ReactionChip(
                    reaction = reaction,
                    popsIn = popsIn,
                    entranceDelayMillis = stagger,
                    enabled = enabled,
                    onToggle = onToggle,
                )
            }
        }
    }
}

/**
 * [popsIn] is only read when the chip first appears; [entranceDelayMillis] staggers a set of chips
 * that arrive in the same frame (R-MOT-5).
 */
@Composable
private fun ReactionChip(
    reaction: ReactionUi,
    popsIn: Boolean,
    enabled: Boolean,
    onToggle: (emoji: String) -> Unit,
    entranceDelayMillis: Long = 0L,
) {
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        if (reaction.isMine) colors.secondaryContainer else colors.surfaceContainerHighest,
        motion.defaultEffectsSpec(),
        label = "reactionContainer",
    )
    // Separates the chip from the bubble it overlaps.
    val border by animateColorAsState(
        if (reaction.isMine) colors.primary else colors.surface,
        motion.defaultEffectsSpec(),
        label = "reactionBorder",
    )
    val haptics = rememberMetoHaptics()
    // Reduce motion keeps the chip's arrival as a fade: the reaction still has to appear, it just
    // does not pop — or fly (R-MOT-8).
    val reduceMotion = rememberMetoReduceMotion()
    // A reaction given from the picker is already in the air: a ghost chip is travelling here, and
    // this chip is where it lands. Taking the flight before the chip is drawn lets the chip wait
    // for it, invisible, and show itself exactly where the ghost stopped.
    val flights = LocalReactionFlights.current
    val flight = remember { if (reduceMotion) null else flights?.take(reaction.emoji) }
    var flightLost by remember { mutableStateOf(false) }
    LaunchedEffect(flight) {
        val pending = flight ?: return@LaunchedEffect
        // The ghost never reported back — the row was recycled, or the flight was dropped. A
        // reaction is never worth losing for the sake of a handoff.
        delay(FLIGHT_HOLD_MILLIS)
        flightLost = true
        pending.release()
    }
    val awaitingGhost = flight != null && !flight.landed && !flightLost
    val arrival = animateFloatAsState(
        if (awaitingGhost) 0f else 1f,
        motion.fastEffectsSpec(),
        label = "reactionArrival",
    )
    val appearance = remember { Animatable(if (popsIn && flight == null) 0f else 1f) }
    val appearanceSpec = if (reduceMotion) motion.fastEffectsSpec<Float>() else motion.fastSpatialSpec<Float>()
    LaunchedEffect(appearance) {
        if (appearance.value < 1f) {
            if (entranceDelayMillis > 0) delay(entranceDelayMillis)
            appearance.animateTo(1f, appearanceSpec)
        }
    }
    val description = stringResource(
        if (reaction.isMine) Res.string.chat_actions_remove_reaction else Res.string.chat_actions_react,
        reaction.emoji,
    )

    // Animated values are read in the layer / draw phase only (no recomposition per frame).
    Box(
        modifier = Modifier
            .sizeIn(minWidth = MetoSpacing.touchTarget, minHeight = MetoSpacing.touchTarget)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button) {
                haptics.toggled(isOn = !reaction.isMine)
                onToggle(reaction.emoji)
            }
            .semantics {
                contentDescription = description
                selected = reaction.isMine
            }
            // The ghost needs somewhere to aim for; the chip's centre is where it stops.
            .onGloballyPositioned { coordinates -> flight?.aim(coordinates.boundsInWindow().center) },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .graphicsLayer {
                    val progress = appearance.value
                    alpha = progress.coerceIn(0f, 1f) * arrival.value
                    if (reduceMotion) return@graphicsLayer
                    val scale = CHIP_ENTER_SCALE + (1f - CHIP_ENTER_SCALE) * progress
                    // It grows up out of the row from its bottom edge, not out of its centre: the
                    // picker it came from is below, so the movement says where it came from.
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - progress) * ChipEnterRise.toPx()
                }
                .clip(CircleShape)
                .drawBehind {
                    drawRect(container)
                    val stroke = ChipBorder.toPx()
                    drawRoundRect(
                        color = border,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(size.height / 2),
                        style = Stroke(stroke),
                    )
                }
                .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val textStyle = MaterialTheme.typography.labelMedium
            Text(text = reaction.emoji, style = textStyle, color = colors.onSurface)
            AnimatedVisibility(
                visible = reaction.count > 1,
                enter = expandHorizontally(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkHorizontally(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
            ) {
                // While the count hides (2 → 1) the last shown number stays.
                AnimatedContent(
                    targetState = reaction.count.coerceAtLeast(2),
                    transitionSpec = {
                        val direction = if (targetState > initialState) 1 else -1
                        (
                            slideInVertically(motion.fastSpatialSpec()) { height -> height * direction } +
                                fadeIn(motion.fastEffectsSpec())
                            ).togetherWith(
                                slideOutVertically(motion.fastSpatialSpec()) { height -> -height * direction } +
                                    fadeOut(motion.fastEffectsSpec()),
                            )
                    },
                    label = "reactionCount",
                ) { count ->
                    Text(
                        text = count.toString(),
                        style = textStyle,
                        color = colors.onSurface,
                        modifier = Modifier.padding(start = MetoSpacing.xxs),
                    )
                }
            }
        }
    }
}
