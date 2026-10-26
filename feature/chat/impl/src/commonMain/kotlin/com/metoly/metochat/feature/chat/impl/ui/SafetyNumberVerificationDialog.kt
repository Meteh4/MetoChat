@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_enter_number
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_number_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_skip
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_title
import org.jetbrains.compose.resources.stringResource

/** How many characters of the safety number are read together, as the number is shown. */
private const val NUMBER_GROUP = 4

/**
 * Safety-number verification, drawn as the app's dialog (R-COMP-52): `MetoAlertDialog` with the
 * app's own field under it, never Material's `AlertDialog` with a `TextField`.
 *
 * Shows the number this device and the peer's share — the same string on both screens — and asks
 * the user to read the other person's off their screen and type it. A match is recorded as
 * verification, which is what turns trust-on-first-use into a number the user actually checked; a
 * mismatch keeps the dialog open, says so under the field, and claims nothing about the device.
 *
 * The number and the comparison live in the ViewModel ([ChatSecurityUi]); this only draws the
 * dialog and reports what was typed, so it has no crypto of its own to get wrong.
 */
@Composable
internal fun SafetyNumberVerificationDialog(
    safetyNumber: String,
    isMismatch: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val enteredNumber = rememberTextFieldState()
    val requiredCharacters = remember(safetyNumber) { safetyNumber.count { it.isLetterOrDigit() } }
    val typedCharacters by remember(enteredNumber) {
        derivedStateOf { enteredNumber.text.count { it.isLetterOrDigit() } }
    }
    // The whole number is what gets compared: a partial one could only ever be "wrong".
    val canConfirm = requiredCharacters > 0 && typedCharacters >= requiredCharacters
    val confirm = { if (canConfirm) onConfirm(enteredNumber.text.toString()) }
    val inputTransformation = remember(requiredCharacters) { SafetyNumberInputTransformation(requiredCharacters) }

    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_e2ee_verify_title),
        body = stringResource(Res.string.chat_e2ee_verify_hint),
        icon = MetoIcons.Lock,
        tint = MetoSettingColors.Privacy,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.chat_e2ee_verify_confirm),
            onClick = confirm,
            enabled = canConfirm,
        ),
        dismiss = MetoDialogAction(
            text = stringResource(Res.string.chat_e2ee_verify_skip),
            onClick = onDismiss,
        ),
    ) {
        MetoSectionCaption(title = stringResource(Res.string.chat_e2ee_verify_number_caption))
        // The number as it is read aloud: grouped, centred, on the theme's own raised surface.
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = safetyNumber.groupedForReading(),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.md),
            )
        }
        MetoTextField(
            state = enteredNumber,
            label = stringResource(Res.string.chat_e2ee_verify_enter_number),
            errorText = if (isMismatch) stringResource(Res.string.chat_e2ee_verify_mismatch) else null,
            // The number is hexadecimal, so the keyboard offers letters as well as digits.
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            onKeyboardAction = { confirm() },
            inputTransformation = inputTransformation,
        )
    }
}

/**
 * [this] safety number as the user reads it: groups of four separated by a space, so the same
 * string on both screens can be compared group by group instead of character by character.
 */
private fun String.groupedForReading(): String =
    filter { it.isLetterOrDigit() }.uppercase().chunked(NUMBER_GROUP).joinToString(" ")

/**
 * Keeps the field to what the number is made of — its characters, in upper case, however the user
 * typed or pasted them, and no more of them than the number has. Spaces and dashes are dropped
 * instead of being counted as part of it, so a number pasted as it is read aloud still fills the
 * field; when nothing needs changing the buffer is left alone, so the cursor does not jump.
 */
private class SafetyNumberInputTransformation(private val maxCharacters: Int) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val current = asCharSequence().toString()
        val normalized = current.filter { it.isSafetyNumberCharacter() }.uppercase().take(maxCharacters)
        if (normalized == current) return
        replace(0, length, normalized)
    }
}

/** A character a safety number is made of: hexadecimal, as `CryptoPlatform.safetyNumberOf` writes it. */
private fun Char.isSafetyNumberCharacter(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
