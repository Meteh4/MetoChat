@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.keyboard.LocalMetoKeyboardDismissal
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
    val isFocused by interactionSource.collectIsFocusedAsState()
    // While the field is being typed in, it carries its own way out of the software keyboard where
    // the platform has none (iOS); the local is null on Android and the desktop (ADR 0061).
    val dismissAction: (() -> Unit)? = LocalMetoKeyboardDismissal.current
    val dismissKeyboard: (() -> Unit)? =
        if (showsKeyboardDismiss(isFocused, dismissAction)) dismissAction else null
    val endIcons: (@Composable () -> Unit)? = if (dismissKeyboard != null) {
        val dismiss = dismissKeyboard
        val callerIcon = trailingIcon
        {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MetoKeyboardDismissButton(onDismiss = dismiss)
                if (callerIcon != null) callerIcon()
            }
        }
    } else {
        trailingIcon
    }
    val shape = MaterialTheme.shapes.large
    val isError = errorText != null
    val glow = rememberFieldGlowModifier(
        interactionSource = interactionSource, shape = shape, isError = isError, focusedColor = focusedColor,
    )

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .then(glow)
                .semantics { if (contentType != null) this.contentType = contentType },
            enabled = enabled,
            label = { Text(label) },
            leadingIcon = leadingIcon?.let { icon -> { Icon(painterResource(icon), contentDescription = null) } },
            trailingIcon = endIcons,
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
