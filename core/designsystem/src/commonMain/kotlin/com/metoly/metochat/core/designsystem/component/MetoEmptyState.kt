@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource

/** The quiet result state or the more welcoming, scrollable first-use state of an empty screen. */
public enum class MetoEmptyStateVariant {
    /** Search results, errors, offline lists, and other short messages. */
    Standard,

    /** A first-use screen with an illustration, a status caption, and one primary action. */
    Welcome,
}

/**
 * A screen with nothing to show, introduced by the shared [MetoIconDisc] (R-COMP-49).
 * [MetoEmptyStateVariant.Standard] keeps the compact treatment of results and errors. The
 * [MetoEmptyStateVariant.Welcome] treatment gives a truly empty main list a conversation-card
 * illustration, stronger type, and room for one action; it scrolls when text scale or the window
 * height leaves too little room. Its artwork is decorative and never repeats the spoken title.
 *
 * @param title the statement to announce as a heading.
 * @param body the explanation or next step beneath it.
 * @param tint the subject's color, used by its disc.
 * @param variant choose Welcome only for a known-empty main list, not a search, offline or error.
 * @param caption short status above the Welcome heading; omitted in Standard states.
 * @param action the one way out of this state; the caller supplies the button and its behavior.
 */
@Composable
public fun MetoEmptyState(
    icon: DrawableResource,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    variant: MetoEmptyStateVariant = MetoEmptyStateVariant.Standard,
    caption: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    if (variant == MetoEmptyStateVariant.Welcome) {
        WelcomeEmptyState(icon, title, body, tint, caption, action, modifier)
    } else {
        Column(
            modifier = modifier.widthIn(max = MetoSpacing.formMaxWidth),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MetoIconDisc(icon = icon, tint = tint, size = MetoEmptyStateDefaults.DiscSize)
            Spacer(Modifier.height(MetoSpacing.lg))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(MetoSpacing.xs))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (action != null) {
                Spacer(Modifier.height(MetoSpacing.xl))
                Box(
                    modifier = Modifier.widthIn(max = MetoEmptyStateDefaults.ActionWidth).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    action()
                }
            }
        }
    }
}

@Composable
private fun WelcomeEmptyState(
    icon: DrawableResource,
    title: String,
    body: String,
    tint: Color,
    caption: String?,
    action: (@Composable () -> Unit)?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val viewportHeight = maxHeight
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = MetoSpacing.formMaxWidth)
                    .fillMaxWidth()
                    .heightIn(min = viewportHeight)
                    .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyStateIllustration(icon, tint)
                Spacer(Modifier.height(MetoSpacing.xl))
                if (caption != null) {
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
                        )
                    }
                    Spacer(Modifier.height(MetoSpacing.lg))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(MetoSpacing.sm))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (action != null) {
                    Spacer(Modifier.height(MetoSpacing.xl))
                    Box(
                        modifier = Modifier.widthIn(max = MetoEmptyStateDefaults.ActionWidth).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        action()
                    }
                }
            }
        }
    }
}

/** Two abstract conversation cards and a subject disc; no actual message content is implied. */
@Composable
private fun EmptyStateIllustration(icon: DrawableResource, tint: Color) {
    Box(
        modifier = Modifier.size(width = WelcomeArtWidth, height = WelcomeArtHeight).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        // A solid graphic field behind the cards, not a glow spilling out of the icon disc.
        Box(Modifier.size(WelcomeFieldSize).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer))
        EmptyStateCard(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ink = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.TopStart).offset(x = MetoSpacing.sm, y = MetoSpacing.md),
        )
        EmptyStateCard(
            color = MaterialTheme.colorScheme.secondaryContainer,
            ink = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.align(Alignment.BottomEnd).offset(x = -MetoSpacing.sm, y = -MetoSpacing.md),
        )
        MetoIconDisc(icon = icon, tint = tint, size = MetoSpacing.floatingActionButtonSize)
    }
}

@Composable
private fun EmptyStateCard(color: Color, ink: Color, modifier: Modifier) {
    Surface(
        modifier = modifier.size(width = WelcomeCardWidth, height = WelcomeCardHeight),
        color = color,
        shape = MaterialTheme.shapes.extraLarge,
        shadowElevation = MetoSpacing.xs,
        border = BorderStroke(MetoBorder.width, MetoBorder.color),
    ) {
        Row(
            modifier = Modifier.padding(MetoSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Box(Modifier.size(MetoSpacing.xl).clip(CircleShape).background(ink.copy(alpha = CARD_AVATAR_ALPHA)))
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                Box(Modifier.width(MetoSpacing.xxxl + MetoSpacing.sm).height(MetoSpacing.xs)
                    .clip(CircleShape).background(ink.copy(alpha = CARD_LINE_ALPHA)))
                Box(Modifier.width(MetoSpacing.xxxl + MetoSpacing.xl).height(MetoSpacing.xs)
                    .clip(CircleShape).background(ink.copy(alpha = CARD_LINE_FAINT_ALPHA)))
            }
        }
    }
}

/** Sizes shared by the standard and welcome treatments. */
public object MetoEmptyStateDefaults {
    /** The standard disc is a step larger than a list tile's. */
    public val DiscSize: Dp = MetoSpacing.floatingActionButtonSize

    /** Keeps an empty-state action readable without making it tablet-wide. */
    public val ActionWidth: Dp = MetoSpacing.formMaxWidth / 2 + MetoSpacing.xxxl
}

private val WelcomeArtWidth: Dp = MetoSpacing.formMaxWidth / 2
private val WelcomeArtHeight: Dp = MetoSpacing.xxxl * 3 + MetoSpacing.xl
private val WelcomeFieldSize: Dp = MetoSpacing.xxxl * 3
private val WelcomeCardWidth: Dp = MetoSpacing.xxxl * 3
private val WelcomeCardHeight: Dp = MetoSpacing.xxxl + MetoSpacing.xl
private const val CARD_AVATAR_ALPHA: Float = 0.18f
private const val CARD_LINE_ALPHA: Float = 0.46f
private const val CARD_LINE_FAINT_ALPHA: Float = 0.24f
