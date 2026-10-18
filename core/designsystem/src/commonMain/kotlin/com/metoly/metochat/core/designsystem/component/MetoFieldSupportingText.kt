@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.haptics.HapticOnNewValue
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * Supporting / error line rendered below a Meto text field (outside the field itself, so the
 * field's bounds are exactly its container and the focus glow can hug the outline).
 * Appears and disappears with an expand/fade animation; a new error plays the error haptic and is
 * announced by screen readers.
 */
@Composable
internal fun MetoFieldSupportingText(
    errorText: String?,
    supportingText: String?,
) {
    val message = errorText?.let { FieldMessage(it, isError = true) }
        ?: supportingText?.let { FieldMessage(it, isError = false) }
    // Keeps the last message while the exit animation runs (plain holder, not snapshot state).
    val lastMessage = remember { arrayOfNulls<FieldMessage>(1) }
    if (message != null) lastMessage[0] = message
    HapticOnNewValue(errorText) { error() }

    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
    ) {
        val shown = message ?: lastMessage[0]
        if (shown != null) {
            Text(
                text = shown.text,
                style = MaterialTheme.typography.bodySmall,
                color = if (shown.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = MetoSpacing.lg, end = MetoSpacing.lg, top = MetoSpacing.xs)
                    // The reason is outside the field, so it is announced when it appears.
                    .semantics { if (shown.isError) liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

private class FieldMessage(val text: String, val isError: Boolean)

/**
 * Height of the label cut-out padding Material 3 adds above an outlined text field's container
 * (half of the minimized label line height).
 */
@Composable
internal fun outlinedLabelTopInset(): Dp = with(LocalDensity.current) {
    MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2
}
