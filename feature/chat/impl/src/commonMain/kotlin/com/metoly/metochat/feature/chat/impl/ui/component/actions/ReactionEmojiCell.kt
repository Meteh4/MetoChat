@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_fewer_reactions
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_more_reactions
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_remove_reaction
import com.metoly.metochat.feature.chat.impl.ui.component.LocalReactionFlights
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Single accessible 48dp emoji reaction button shared by both the quick-reaction bar and the
 * expanded emoji grid. Scale, disabled alpha, and entrance animations run exclusively inside
 * `graphicsLayer` (`R-MOT-4`, `R-COMP-20`).
 */
@Composable
internal fun ReactionEmojiCell(
    emoji: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    entranceIndex: Int? = null,
    showRestContainer: Boolean = false,
) {
    val spokenTarget = remember(emoji) { ReactionEmojiCatalog.accessibilityLabel(emoji) }
    val description = stringResource(
        if (isSelected) Res.string.chat_actions_remove_reaction else Res.string.chat_actions_react,
        spokenTarget,
    )
    val containerColor = when {
        isSelected -> MaterialTheme.colorScheme.secondaryContainer
        showRestContainer -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }
    val glyphSize = clampedEmojiFontSize()
    // The tapped emoji is where the reaction comes from: its place on screen is handed to a
    // flight, which the chip on the bubble then lands (R-MOT-9).
    val flights = LocalReactionFlights.current
    // With reduce motion on the reaction does not travel: the chip shows up where it belongs
    // (R-MOT-8).
    val reduceMotion = rememberMetoReduceMotion()
    var origin by remember { mutableStateOf<Offset?>(null) }

    CircularReactionTarget(
        isSelected = isSelected,
        enabled = enabled,
        restingScale = if (isSelected) EMOJI_SELECTED_SCALE else 1f,
        containerColor = containerColor,
        contentDescription = description,
        onClick = {
            // Launched before the action: the sheet closes on the tap, and the flight has to
            // outlive it.
            val from = origin
            if (flights != null && !reduceMotion && from != null) flights.launch(emoji, from)
            onClick()
        },
        entranceIndex = entranceIndex,
        modifier = modifier.onGloballyPositioned { coordinates ->
            origin = coordinates.boundsInWindow().center
        },
    ) {
        Text(text = emoji, fontSize = glyphSize, lineHeight = glyphSize, softWrap = false)
    }
}

/**
 * Trailing circular toggle at the end of `QUICK_REACTIONS`: opens the full emoji picker and morphs
 * `+` smoothly into `×` via a 45° spatial spring rotation in `graphicsLayer`.
 */
@Composable
internal fun MoreReactionsToggleButton(
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    entranceIndex: Int? = null,
) {
    val motion = MaterialTheme.motionScheme
    val rotation by animateFloatAsState(
        targetValue = if (isExpanded) EXPANDED_ICON_ROTATION else 0f,
        animationSpec = motion.fastSpatialSpec(),
        label = "moreReactionsRotation",
    )
    val containerColor by animateColorAsState(
        targetValue = if (isExpanded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        animationSpec = motion.fastEffectsSpec(),
        label = "moreReactionsContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isExpanded) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = motion.fastEffectsSpec(),
        label = "moreReactionsContent",
    )
    val description = stringResource(
        if (isExpanded) Res.string.chat_actions_fewer_reactions else Res.string.chat_actions_more_reactions,
    )

    CircularReactionTarget(
        isSelected = isExpanded,
        enabled = enabled,
        restingScale = 1f,
        containerColor = containerColor,
        contentDescription = description,
        onClick = onToggle,
        entranceIndex = entranceIndex,
        modifier = modifier,
    ) {
        Icon(
            painter = painterResource(MetoIcons.Add),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.graphicsLayer { rotationZ = rotation },
        )
    }
}

@Composable
private fun CircularReactionTarget(
    isSelected: Boolean,
    enabled: Boolean,
    restingScale: Float,
    containerColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
    entranceIndex: Int?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val entrance = rememberStaggeredEntrance(entranceIndex)
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) EMOJI_PRESSED_SCALE else restingScale,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "reactionTargetScale",
    )
    val enabledFactor = if (enabled) 1f else REACTION_DISABLED_ALPHA
    Box(
        modifier = modifier
            .size(MetoSpacing.touchTarget)
            .graphicsLayer {
                val enterScale = EMOJI_ENTER_SCALE + (1f - EMOJI_ENTER_SCALE) * entrance
                scaleX = enterScale * scale
                scaleY = enterScale * scale
                alpha = entrance.coerceIn(0f, 1f) * enabledFactor
            }
            .clip(CircleShape)
            .clickable(enabled = enabled, interactionSource = interactionSource, indication = null, onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                selected = isSelected
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(MetoSpacing.avatarEditButtonSize).clip(CircleShape).background(containerColor),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
private fun rememberStaggeredEntrance(entranceIndex: Int?): Float {
    if (entranceIndex == null) return 1f
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val appearance = remember { Animatable(0f) }
    LaunchedEffect(appearance) {
        delay((entranceIndex * EMOJI_STAGGER_MILLIS).milliseconds)
        appearance.animateTo(1f, spec)
    }
    return appearance.value
}

/** Keeps emoji glyphs readable at 200% font scale without overflowing a 40dp circle (`R-COMP-31`). */
@Composable
private fun clampedEmojiFontSize(): TextUnit {
    val scale = LocalDensity.current.fontScale
    return (EMOJI_GLYPH_BASE_SP * (scale.coerceIn(1f, MAX_EMOJI_FONT_SCALE) / scale)).sp
}

private const val EMOJI_STAGGER_MILLIS = 30L
private const val EMOJI_ENTER_SCALE = 0.4f
private const val EMOJI_GLYPH_BASE_SP = 22f
private const val MAX_EMOJI_FONT_SCALE = 1.25f
private const val EMOJI_PRESSED_SCALE = 0.85f
private const val EMOJI_SELECTED_SCALE = 1.12f
private const val EXPANDED_ICON_ROTATION = 45f
private const val REACTION_DISABLED_ALPHA = 0.38f
