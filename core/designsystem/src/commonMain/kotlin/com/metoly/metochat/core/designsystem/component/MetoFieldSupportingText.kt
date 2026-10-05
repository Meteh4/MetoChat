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
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * Supporting / error line rendered below a Meto text field (outside the field itself, so the
 * field's bounds are exactly its container and the focus glow can hug the outline).
 * Appears and disappears with an expand/fade animation.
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
                modifier = Modifier.padding(start = MetoSpacing.lg, end = MetoSpacing.lg, top = MetoSpacing.xs),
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
