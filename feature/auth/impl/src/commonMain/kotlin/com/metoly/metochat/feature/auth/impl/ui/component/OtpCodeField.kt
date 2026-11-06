@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.noteKeyboardFocus
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.domain.validation.OtpCodeValidator

/** Numeric one-time-code field. Pasted text like "123 456" is reduced to its digits. */
@Composable
internal fun OtpCodeField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    errorText: String? = null,
    supportingText: String? = null,
    imeAction: ImeAction = ImeAction.Done,
    onKeyboardAction: KeyboardActionHandler? = null,
) {
    MetoTextField(
        state = state,
        label = label,
        // A number pad has no return key to press, so this is where the keyboard's being up is
        // noted: the sheet behind the field dismisses by tap while it is (rememberTapToDismissKeyboard).
        modifier = modifier.onFocusChanged { noteKeyboardFocus(it.isFocused) },
        enabled = enabled,
        errorText = errorText,
        supportingText = supportingText,
        leadingIcon = MetoIcons.Mail,
        contentType = ContentType.SmsOtpCode,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = imeAction,
            autoCorrectEnabled = false,
        ),
        onKeyboardAction = onKeyboardAction,
        inputTransformation = OtpInputTransformation,
    )
}

/** Keeps only ASCII digits and caps the length at the longest OTP Supabase can send. */
private object OtpInputTransformation : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val current = asCharSequence()
        if (current.length <= OtpCodeValidator.MAX_LENGTH && current.all { it in '0'..'9' }) return
        val sanitized = current.filter { it in '0'..'9' }.take(OtpCodeValidator.MAX_LENGTH)
        replace(0, length, sanitized)
    }
}
