@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.keyboard.LocalMetoKeyboardDismissal
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

private const val DEFAULT_MAX_LINES = 6

/** One line tall: a pill. Taller fields (more lines, a [MetoMessageField] header) keep the corners. */
private val FieldMinHeight = 60.dp
private val FieldShape = RoundedCornerShape(FieldMinHeight / 2)
private val ActionSize = 48.dp

/** Puts the action button in the field's end cap, the same distance from the top, end and bottom. */
private val ActionInset = (FieldMinHeight - ActionSize) / 2
private val TextStartPadding = 20.dp

/**
 * The message composer field: an iOS-style glass pill ([MetoGlassSurface], fully blurred,
 * untinted by default) that grows up to [maxLines]
 * before it scrolls, with the Meto neon glow while focused. The text lives in [state]
 * (R-PERF-10), so typing recomposes nothing but the field.
 *
 * The buttons sit inside the pill and stay at its bottom as it grows, centered on the last line.
 *
 * @param header Shown inside the glass above the text, e.g. the quoted message or picked files.
 * @param replacement Shown instead of the text input while not null, e.g. a voice recording.
 *   The text is kept.
 * @param trailingIcon Field actions after the text, e.g. attaching a file.
 * @param action The main button in the pill's end cap, e.g. send. It gets a 48dp square.
 * @param glassTint A color laid over the glass, e.g. a dark tint over bright photos.
 */
@Composable
public fun MetoMessageField(
    state: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
    inputTransformation: InputTransformation? = null,
    maxLines: Int = DEFAULT_MAX_LINES,
    header: (@Composable () -> Unit)? = null,
    replacement: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    glassTint: Color? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    // The pill carries the keyboard's way out while it is being typed in, where the platform has
    // none of its own (iOS): a control in the field instead of a gesture on the screen (ADR 0061).
    val dismissAction: (() -> Unit)? = LocalMetoKeyboardDismissal.current
    val dismissKeyboard: (() -> Unit)? =
        if (showsKeyboardDismiss(isFocused, dismissAction)) dismissAction else null
    val glowStrength = rememberFocusGlowStrength(interactionSource)
    val colors = MaterialTheme.colorScheme

    // Fully diffused glass, like the iOS message field; untinted unless the caller needs it.
    MetoGlassSurface(
        modifier = modifier.neonGlow(shape = FieldShape, color = colors.primary, strength = { glowStrength.value }),
        shape = FieldShape,
        tint = glassTint,
        fullyBlurred = true,
    ) {
        Column {
            if (header != null) header()
            Row(verticalAlignment = Alignment.Bottom) {
                Box(
                    modifier = Modifier.weight(1f).heightIn(min = FieldMinHeight),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (replacement != null) {
                        replacement()
                    } else {
                        MessageInput(
                            state = state,
                            placeholder = placeholder,
                            inputTransformation = inputTransformation,
                            maxLines = maxLines,
                            interactionSource = interactionSource,
                        )
                    }
                }
                if (dismissKeyboard != null) {
                    Box(modifier = Modifier.height(FieldMinHeight), contentAlignment = Alignment.Center) {
                        MetoKeyboardDismissButton(onDismiss = dismissKeyboard)
                    }
                }
                if (trailingIcon != null) {
                    Box(modifier = Modifier.height(FieldMinHeight), contentAlignment = Alignment.Center) {
                        trailingIcon()
                    }
                }
                if (action != null) {
                    Box(
                        modifier = Modifier.padding(ActionInset).size(ActionSize),
                        contentAlignment = Alignment.Center,
                        propagateMinConstraints = true,
                    ) {
                        action()
                    }
                } else if (trailingIcon == null) {
                    Box(modifier = Modifier.size(width = MetoSpacing.lg, height = FieldMinHeight))
                }
            }
        }
    }
}

@Composable
private fun MessageInput(
    state: TextFieldState,
    placeholder: String,
    inputTransformation: InputTransformation?,
    maxLines: Int,
    interactionSource: MutableInteractionSource,
) {
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyLarge
    val isEmpty by remember(state) { derivedStateOf { state.text.isEmpty() } }

    BasicTextField(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        inputTransformation = inputTransformation,
        textStyle = textStyle.copy(color = colors.onSurface),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = maxLines),
        interactionSource = interactionSource,
        cursorBrush = SolidColor(colors.primary),
        decorator = TextFieldDecorator { innerTextField ->
            // Padding inside the decorator: a tap anywhere on the pill's text area focuses it.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = FieldMinHeight)
                    .padding(start = TextStartPadding, end = MetoSpacing.xs, top = MetoSpacing.md, bottom = MetoSpacing.md),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (isEmpty) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}
