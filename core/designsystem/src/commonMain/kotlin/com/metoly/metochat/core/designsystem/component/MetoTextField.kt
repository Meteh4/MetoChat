@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.keyboard.LocalKeyboardTapToDismiss
import com.metoly.metochat.core.designsystem.keyboard.escapesFieldOnEscapeKey
import com.metoly.metochat.core.designsystem.keyboard.noteKeyboardFocus
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.keyboard.softwareKeyboardCanDismiss
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * Outlined text field with large rounded corners and a soft neon glow while focused; single-line
 * unless [lineLimits] asks for a growing multi-line area (a bio, a description). Supporting /
 * error text animates in below the field.
 *
 * @param lineLimits [TextFieldLineLimits.SingleLine] by default; [TextFieldLineLimits.MultiLine]
 *   makes the field grow with its text between the given line counts, with Enter inserting a line
 *   break instead of acting.
 * @param focusedColor Optional section accent for the focus glow; `null` keeps the standard
 *   theme appearance. Error styling always takes precedence.
 * @param focusedContentColor Contrast-safe shade of [focusedColor] for the outline, small label,
 *   caret and icons. Defaults to [focusedColor] for callers whose accent is already readable.
 *
 * While a field holds focus on a platform with no system keyboard dismissal (iOS) it carries
 * [MetoHideKeyboardButton] as its trailing icon: a number pad has no return key to press, and a
 * field in a form has nothing to scroll, so the field itself offers the way out. A caller's own
 * [trailingIcon] (a clear button, a badge) keeps its place and comes back when the keyboard goes. A
 * screen that dismisses by tap ([LocalKeyboardTapToDismiss]) or a desktop field gets neither.
 */
@Composable
public fun MetoTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    errorText: String? = null,
    supportingText: String? = null,
    leadingIcon: DrawableResource? = null,
    contentType: ContentType? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    inputTransformation: InputTransformation? = null,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
    focusedColor: Color? = null,
    focusedContentColor: Color? = focusedColor,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.large
    val isError = errorText != null
    val glow = rememberFieldGlowModifier(
        interactionSource = interactionSource, shape = shape, isError = isError, focusedColor = focusedColor,
    )
    // The field's own way out of the keyboard, where nothing else can take it (see the KDoc).
    val dismissKeyboard = rememberKeyboardDismisser()
    var isFocused by remember { mutableStateOf(false) }
    val showsExit = softwareKeyboardCanDismiss && !LocalKeyboardTapToDismiss.current

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .then(glow)
                .semantics { if (contentType != null) this.contentType = contentType }
                .onFocusChanged {
                    isFocused = it.isFocused
                    noteKeyboardFocus(it.isFocused)
                }
                // Desktop: Escape leaves the field, the way it leaves a field anywhere on a desktop.
                .onPreviewKeyEvent { event ->
                    val isEscape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                    if (isEscape && escapesFieldOnEscapeKey) dismissKeyboard()
                    isEscape && escapesFieldOnEscapeKey
                },
            enabled = enabled,
            label = { Text(label) },
            leadingIcon = leadingIcon?.let { icon -> { Icon(painterResource(icon), contentDescription = null) } },
            // One place in the end cap: the way out while the keyboard is up, the caller's own
            // control otherwise, so nothing jumps and nothing is lost.
            trailingIcon = when {
                isFocused && showsExit -> {
                    {
                        MetoHideKeyboardButton(keyboardIsOpen = true)
                    }
                }
                else -> trailingIcon
            },
            isError = isError,
            inputTransformation = inputTransformation,
            keyboardOptions = keyboardOptions,
            onKeyboardAction = onKeyboardAction,
            lineLimits = lineLimits,
            shape = shape,
            interactionSource = interactionSource,
            colors = metoOutlinedFieldColors(focusedContentColor),
        )
        MetoFieldSupportingText(errorText = errorText, supportingText = supportingText)
    }
}

/** Keep Material defaults unless a destination supplies a readable focus foreground. */
@Composable
internal fun metoOutlinedFieldColors(focusedContentColor: Color?): TextFieldColors =
    if (focusedContentColor == null) {
        OutlinedTextFieldDefaults.colors()
    } else {
        OutlinedTextFieldDefaults.colors(
            focusedBorderColor = focusedContentColor,
            focusedLabelColor = focusedContentColor,
            focusedLeadingIconColor = focusedContentColor,
            focusedTrailingIconColor = focusedContentColor,
            cursorColor = focusedContentColor,
        )
    }
