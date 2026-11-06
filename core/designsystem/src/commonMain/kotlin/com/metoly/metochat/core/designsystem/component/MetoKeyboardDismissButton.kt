@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_hide_keyboard
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The icon inside the field's end cap; the touch target stays the 48dp IconButton has. */
private val ButtonSize = 40.dp

/**
 * The way out of the software keyboard on a platform that has none of its own (iOS): the button a
 * text field shows **while it is being typed in**, which clears the field's focus and takes the
 * keyboard away (ADR 0061).
 *
 * Fields own it rather than the shell, because the control belongs to the field the user is typing
 * in: the chat's message field, every form on the auth screens, the profile, group and poll sheets,
 * the pickers. A field asks for it with the shell's [com.metoly.metochat.core.designsystem.keyboard.LocalMetoKeyboardDismissal],
 * which is `null` on the platforms that have a dismissal of their own — there is nothing to show
 * on Android, where back closes the keyboard, or on the desktop, where clearing the focus would
 * cost the user Enter-to-send.
 *
 * [onDismiss] is `null` when the platform needs no button; then this composes nothing at all.
 */
/**
 * Whether a field shows the button: only the field being typed in has anything to dismiss, and only
 * where the platform has no dismissal of its own — the shell provides `null` there
 * ([com.metoly.metochat.core.designsystem.keyboard.LocalMetoKeyboardDismissal], ADR 0061).
 */
internal fun showsKeyboardDismiss(isFocused: Boolean, dismissAction: (() -> Unit)?): Boolean =
    isFocused && dismissAction != null

@Composable
public fun MetoKeyboardDismissButton(
    onDismiss: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (onDismiss == null) return
    IconButton(onClick = onDismiss, modifier = modifier.size(ButtonSize)) {
        Icon(
            painter = painterResource(MetoIcons.KeyboardHide),
            contentDescription = stringResource(Res.string.designsystem_hide_keyboard),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
