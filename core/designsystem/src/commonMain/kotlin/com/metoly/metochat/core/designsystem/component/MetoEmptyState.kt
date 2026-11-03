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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource

/** The quiet result state or the more welcoming, scrollable first-use state of an empty screen. */
public enum class MetoEmptyStateVariant {
    /** Search results, errors, offline lists, and other short messages. */
    Standard,

    /** A known-empty main list with decorative conversation cards and one primary action. */
    Welcome,
}

/**
 * A screen with nothing to show (R-COMP-49). [MetoEmptyStateVariant.Standard] keeps the compact
 * icon, title and body for results, errors and offline uncertainty. [MetoEmptyStateVariant.Welcome]
 * replaces that icon with shared, purely decorative conversation artwork for a truly empty main
 * list; it scrolls when text scale or the window height leaves too little room.
 *
 * @param icon the subject disc in Standard; pass null in Welcome, whose artwork needs no icon.
 * @param title the statement to announce as a heading.
 * @param body the explanation or next step beneath it.
 * @param tint the Standard disc's color; Welcome uses theme colors for its artwork.
 * @param variant choose Welcome only for a known-empty main list, not search, offline or error.
 * @param action the one way out of this state; the caller supplies the button and its behavior.
 */
@Composable
public fun MetoEmptyState(
    icon: DrawableResource?,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    variant: MetoEmptyStateVariant = MetoEmptyStateVariant.Standard,
    action: (@Composable () -> Unit)? = null,
) {
    if (variant == MetoEmptyStateVariant.Welcome) {
        WelcomeEmptyState(title, body, action, modifier)
    } else {
        Column(
            modifier = modifier.widthIn(max = MetoSpacing.formMaxWidth),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MetoIconDisc(
                icon = requireNotNull(icon) { "Standard empty states require an icon" },
                tint = tint,
                size = MetoEmptyStateDefaults.DiscSize,
            )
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
    title: String,
    body: String,
    action: (@Composable () -> Unit)?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val viewportHeight = maxHeight
        val compact = viewportHeight < WelcomeArtDefaults.CompactHeightThreshold
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = WelcomeArtDefaults.WelcomeContentWidth)
                    .fillMaxWidth()
                    .heightIn(min = viewportHeight)
                    .padding(
                        horizontal = MetoSpacing.lg,
                        vertical = if (compact) MetoSpacing.sm else MetoSpacing.xl,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyStateIllustration(compact)
                Spacer(Modifier.height(if (compact) MetoSpacing.md else MetoSpacing.xl))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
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
                    Spacer(Modifier.height(if (compact) MetoSpacing.lg else MetoSpacing.xxl))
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

/** Two overlapping conversations rather than a generic subject icon or loading-style skeletons. */
@Composable
private fun EmptyStateIllustration(compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .widthIn(max = WelcomeArtDefaults.IllustrationWidth)
            .fillMaxWidth()
            .height(if (compact) WelcomeArtDefaults.CompactIllustrationHeight else WelcomeArtDefaults.IllustrationHeight)
            .clearAndSetSemantics { },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(if (compact) WelcomeArtDefaults.CompactGlowSize else WelcomeArtDefaults.GlowSize)
                .background(
                    brush = Brush.radialGradient(
                        listOf(colors.primaryContainer.copy(alpha = 0.8f), colors.primaryContainer.copy(alpha = 0f)),
                    ),
                    shape = CircleShape,
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = -MetoSpacing.lg, y = MetoSpacing.xl)
                .size(MetoSpacing.sm)
                .background(colors.tertiary.copy(alpha = 0.6f), CircleShape),
        )
        WelcomeMessageCard(
            prominent = false,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = MetoSpacing.lg, y = MetoSpacing.md)
                .size(
                    width = if (compact) WelcomeArtDefaults.CompactBackWidth else WelcomeArtDefaults.BackWidth,
                    height = if (compact) WelcomeArtDefaults.CompactBackHeight else WelcomeArtDefaults.BackHeight,
                )
                .graphicsLayer { rotationZ = -7f },
        )
        WelcomeMessageCard(
            prominent = true,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = -MetoSpacing.sm, y = -MetoSpacing.sm)
                .size(
                    width = if (compact) WelcomeArtDefaults.CompactFrontWidth else WelcomeArtDefaults.FrontWidth,
                    height = if (compact) WelcomeArtDefaults.CompactFrontHeight else WelcomeArtDefaults.FrontHeight,
                )
                .graphicsLayer { rotationZ = 5f },
        )
    }
}

@Composable
private fun WelcomeMessageCard(prominent: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = if (prominent) colors.surfaceContainerLow else colors.surfaceContainerHigh,
        border = BorderStroke(MetoBorder.width, MetoBorder.color),
        shadowElevation = if (prominent) MetoSpacing.sm else MetoSpacing.xs,
    ) {
        Column(
            modifier = Modifier.padding(MetoSpacing.md),
            verticalArrangement = Arrangement.Center,
        ) {
            WelcomeMessageRow(outgoing = false, prominent = prominent)
            Spacer(Modifier.height(MetoSpacing.sm))
            WelcomeMessageRow(outgoing = true, prominent = prominent)
        }
    }
}

@Composable
private fun WelcomeMessageRow(outgoing: Boolean, prominent: Boolean) {
    val colors = MaterialTheme.colorScheme
    val avatarSize = if (prominent) MetoSpacing.xl else MetoSpacing.lg
    val bubbleHeight = if (prominent) MetoSpacing.xl else MetoSpacing.lg
    val avatarColor = if (outgoing) colors.tertiaryContainer else colors.secondaryContainer
    val bubbleColor = if (outgoing) colors.primaryContainer else colors.surfaceContainerHighest
    val bubbleWidth = when {
        prominent && outgoing -> WelcomeArtDefaults.FrontReplyWidth
        prominent -> WelcomeArtDefaults.FrontMessageWidth
        outgoing -> WelcomeArtDefaults.BackReplyWidth
        else -> WelcomeArtDefaults.BackMessageWidth
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!outgoing) {
            Box(Modifier.size(avatarSize).background(avatarColor, CircleShape))
            Spacer(Modifier.width(MetoSpacing.sm))
        }
        Box(
            Modifier
                .size(width = bubbleWidth, height = bubbleHeight)
                .background(
                    bubbleColor,
                    RoundedCornerShape(
                        topStart = MetoSpacing.md,
                        topEnd = MetoSpacing.md,
                        bottomStart = if (outgoing) MetoSpacing.md else MetoSpacing.xs,
                        bottomEnd = if (outgoing) MetoSpacing.xs else MetoSpacing.md,
                    ),
                ),
        )
        if (outgoing) {
            Spacer(Modifier.width(MetoSpacing.sm))
            Box(Modifier.size(avatarSize).background(avatarColor, CircleShape))
        }
    }
}

/** Sizes shared with callers of the standard and welcome empty states. */
public object MetoEmptyStateDefaults {
    /** The standard disc is a step larger than a list tile's. */
    public val DiscSize: Dp = MetoSpacing.floatingActionButtonSize

    /** Keeps an empty-state action readable without making it tablet-wide. */
    public val ActionWidth: Dp = MetoSpacing.formMaxWidth / 2 + MetoSpacing.xxxl
}

private object WelcomeArtDefaults {
    val WelcomeContentWidth: Dp = 384.dp
    val CompactHeightThreshold: Dp = 460.dp
    val IllustrationWidth: Dp = 280.dp
    val IllustrationHeight: Dp = 188.dp
    val CompactIllustrationHeight: Dp = 142.dp
    val GlowSize: Dp = 196.dp
    val CompactGlowSize: Dp = 148.dp
    val BackWidth: Dp = 152.dp
    val BackHeight: Dp = 86.dp
    val FrontWidth: Dp = 184.dp
    val FrontHeight: Dp = 112.dp
    val CompactBackWidth: Dp = 136.dp
    val CompactBackHeight: Dp = 78.dp
    val CompactFrontWidth: Dp = 164.dp
    val CompactFrontHeight: Dp = 96.dp
    val FrontMessageWidth: Dp = 96.dp
    val FrontReplyWidth: Dp = 72.dp
    val BackMessageWidth: Dp = 68.dp
    val BackReplyWidth: Dp = 52.dp
}
