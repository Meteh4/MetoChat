@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource

/**
 * A screen with nothing to show: the subject in a [MetoIconDisc] (R-COMP-49), what it means, one
 * quieter line about why or what to do, and optionally the way out of it.
 *
 * Every empty state of the app is this one component, so "no chats yet", "nothing matched" and
 * "nothing archived" read as the same news told three ways — and never as three different layouts.
 * The action is the caller's button: the component lays it out and says nothing about what it does
 * (`TextButton` and `FilledTonalButton` both fit here).
 *
 * @param title what is empty, said as a statement ("No archived chats").
 * @param body the one line under it: why, or what to do about it.
 * @param tint the subject's color, which lights the disc and paints its icon.
 * @param action the way out, when there is one; `null` for a state the user can only leave.
 */
@Composable
public fun MetoEmptyState(
    icon: DrawableResource,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    action: (@Composable () -> Unit)? = null,
) {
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
            action()
        }
    }
}

public object MetoEmptyStateDefaults {
    /** The disc is the screen's subject, so it is a step larger than a list tile's. */
    public val DiscSize: Dp = MetoSpacing.floatingActionButtonSize
}
