@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.LocalKeyboardTapToDismiss
import com.metoly.metochat.core.designsystem.keyboard.escapesFieldOnEscapeKey
import com.metoly.metochat.core.designsystem.keyboard.noteKeyboardFocus
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.keyboard.softwareKeyboardCanDismiss
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_hide_password
import com.metoly.metochat.core.designsystem.resources.designsystem_show_password
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Secure password field with a show/hide toggle and autofill hints.
 *
 * While it holds focus on iOS it carries the shared hide-keyboard button in the place its
 * show/hide toggle keeps, like the other fields (ADR 0061).
 *
 * @param isNewPassword `true` on sign-up / reset so password managers offer to generate and save.
 * @param focusedColor Optional section accent for the focus glow; `null` keeps the theme primary.
 * @param focusedContentColor Contrast-safe focus outline, label, caret and icon color; defaults
 *   to [focusedColor] when the accent is already readable. Errors remain red.
 */
@Composable
public fun MetoPasswordField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    errorText: String? = null,
    supportingText: String? = null,
    isNewPassword: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onKeyboardAction: KeyboardActionHandler? = null,
    focusedColor: Color? = null,
    focusedContentColor: Color? = focusedColor,
) {
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.large
    val isError = errorText != null
    val glow = rememberFieldGlowModifier(
        interactionSource = interactionSource, shape = shape, isError = isError, focusedColor = focusedColor,
    )
    // The same end-cap rule as the other fields: the way out of the keyboard while it is up, the
    // show/hide toggle otherwise (iOS only; see MetoTextField).
    val dismissKeyboard = rememberKeyboardDismisser()
    var isFocused by remember { mutableStateOf(false) }
    val showsExit = softwareKeyboardCanDismiss && !LocalKeyboardTapToDismiss.current

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedSecureTextField(
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .then(glow)
                .semantics { contentType = if (isNewPassword) ContentType.NewPassword else ContentType.Password }
                .onFocusChanged {
                    isFocused = it.isFocused
                    noteKeyboardFocus(it.isFocused)
                }
                // Desktop: Escape leaves the field, as it does everywhere on a desktop.
                .onPreviewKeyEvent { event ->
                    val isEscape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                    if (isEscape && escapesFieldOnEscapeKey) dismissKeyboard()
                    isEscape && escapesFieldOnEscapeKey
                },
            enabled = enabled,
            label = { Text(label) },
            leadingIcon = { Icon(painterResource(MetoIcons.Lock), contentDescription = null) },
            trailingIcon = if (isFocused && showsExit) {
                {
                    MetoHideKeyboardButton(keyboardIsOpen = true)
                }
            } else {
                {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            painter = painterResource(if (passwordVisible) MetoIcons.VisibilityOff else MetoIcons.Visibility),
                            contentDescription = stringResource(
                                if (passwordVisible) Res.string.designsystem_hide_password else Res.string.designsystem_show_password,
                            ),
                        )
                    }
                }
            },
            isError = isError,
            textObfuscationMode = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = imeAction,
                autoCorrectEnabled = false,
            ),
            onKeyboardAction = onKeyboardAction,
            shape = shape,
            interactionSource = interactionSource,
            colors = metoOutlinedFieldColors(focusedContentColor),
        )
        MetoFieldSupportingText(errorText = errorText, supportingText = supportingText)
    }
}
