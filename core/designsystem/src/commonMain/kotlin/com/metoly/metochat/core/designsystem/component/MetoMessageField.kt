package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization

private const val DEFAULT_MAX_LINES = 6

/**
 * Multi-line message composer field: a pill-shaped outlined field without a label, growing up to
 * [maxLines] before it scrolls, with the Meto neon glow while focused. The text lives in [state]
 * (R-PERF-10), so typing recomposes nothing but the field. [trailingIcon] holds field actions
 * (e.g. attaching a file).
 */
@Composable
public fun MetoMessageField(
    state: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
    inputTransformation: InputTransformation? = null,
    maxLines: Int = DEFAULT_MAX_LINES,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.extraLarge
    val colors = MaterialTheme.colorScheme
    val glowStrength = rememberFocusGlowStrength(interactionSource)

    OutlinedTextField(
        state = state,
        modifier = modifier.neonGlow(shape = shape, color = colors.primary, strength = { glowStrength.value }),
        placeholder = { Text(placeholder) },
        trailingIcon = trailingIcon,
        inputTransformation = inputTransformation,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = maxLines),
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = colors.surfaceContainerHigh,
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedBorderColor = colors.outlineVariant,
        ),
        interactionSource = interactionSource,
    )
}
