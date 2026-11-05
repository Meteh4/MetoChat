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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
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
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.large
    val isError = errorText != null
    val glow = rememberFieldGlowModifier(interactionSource = interactionSource, shape = shape, isError = isError)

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
            trailingIcon = trailingIcon,
            isError = isError,
            inputTransformation = inputTransformation,
            keyboardOptions = keyboardOptions,
            onKeyboardAction = onKeyboardAction,
            lineLimits = lineLimits,
            shape = shape,
            interactionSource = interactionSource,
        )
        MetoFieldSupportingText(errorText = errorText, supportingText = supportingText)
    }
}
