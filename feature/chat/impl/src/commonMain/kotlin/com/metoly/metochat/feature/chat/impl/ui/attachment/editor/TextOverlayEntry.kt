@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_text_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_text_done
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_text_placeholder
import com.metoly.metochat.feature.chat.impl.ui.model.TextStyleUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** A text being typed for the photo: a new one, or [initialText] of an existing one. */
internal class TextEntry(val id: String?, val initialText: String)

/**
 * The text entry over the editor: a dim scrim, the text being typed large and centered in its
 * color and style, the keyboard under it, and done / cancel in the top corners. Typing is the
 * only thing on screen; the canvas hides the text being edited meanwhile.
 */
@Composable
internal fun TextOverlayEntry(
    entry: TextEntry,
    color: Int,
    style: TextStyleUi,
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fieldState = rememberTextFieldState(entry.initialText)
    val focusRequester = remember { FocusRequester() }
    val isEmpty by remember(fieldState) { derivedStateOf { fieldState.text.isEmpty() } }
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }
    val commit = { onDone(fieldState.text.toString().trim()) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = SCRIM_ALPHA))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { commit() }
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            MetoGlassIconButton(onClick = onCancel, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.Close),
                    contentDescription = stringResource(Res.string.chat_media_editor_text_cancel),
                )
            }
            MetoGlassIconButton(onClick = commit, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.Check),
                    contentDescription = stringResource(Res.string.chat_media_editor_text_done),
                )
            }
        }
        Column(
            modifier = Modifier.align(Alignment.Center).padding(MetoSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (isEmpty) {
                Text(
                    text = stringResource(Res.string.chat_media_editor_text_placeholder),
                    style = entryTextStyle(Color.White.copy(alpha = PLACEHOLDER_ALPHA), TextStyleUi.Plain),
                )
            }
            BasicTextField(
                state = fieldState,
                modifier = Modifier
                    .widthIn(max = MetoSpacing.formMaxWidth)
                    .styledBackdrop(style, Color(color))
                    .focusRequester(focusRequester),
                textStyle = entryTextStyle(Color(color), style),
                cursorBrush = SolidColor(Color(color)),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = MAX_LINES),
                inputTransformation = InputTransformation.maxLength(MAX_TEXT_LENGTH),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { commit() },
            )
        }
    }
}

/** Large, centered and bold, in the color the text will have; the outline style draws a stroke. */
@Composable
private fun entryTextStyle(color: Color, style: TextStyleUi): TextStyle {
    val base = MaterialTheme.typography.headlineMedium.copy(
        color = color,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        fontSize = ENTRY_FONT_SIZE,
    )
    return if (style == TextStyleUi.Outline) base.copy(drawStyle = Stroke(width = OUTLINE_WIDTH)) else base
}

/** The pill style shows its contrast backing while typing, so the result is no surprise. */
private fun Modifier.styledBackdrop(style: TextStyleUi, color: Color): Modifier = when (style) {
    TextStyleUi.Pill -> clip(RoundedCornerShape(PillCorner))
        .background(color.contrast().copy(alpha = PILL_ALPHA))
        .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs)
    else -> this
}

private const val SCRIM_ALPHA = 0.6f
private const val PLACEHOLDER_ALPHA = 0.6f
private const val PILL_ALPHA = 0.85f
private const val MAX_LINES = 6
private const val MAX_TEXT_LENGTH = 200
private const val OUTLINE_WIDTH = 4f
private val ENTRY_FONT_SIZE = 32.sp
private val PillCorner = 14.dp
