@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.metoly.metochat.core.common.qr.QrCodeEncoder
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.qrcode.MetoQrCode
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_accept
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_body
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_later
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_title
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_safety_number_qr_a11y
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_enter_number
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint_verified
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_number_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_qr_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_report_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_scan
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_skip
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_title
import org.jetbrains.compose.resources.stringResource

/**
 * Safety-number verification, drawn as the app's dialog (R-COMP-52): `MetoAlertDialog` with the
 * app's own field under it, never Material's `AlertDialog` with a `TextField`.
 *
 * Shows the number this device and the peer's share — the same string on both screens — and asks
 * the user to read the other person's off their screen and type it. A match is recorded as
 * verification, which is what turns trust-on-first-use into a number the user actually checked; a
 * mismatch keeps the dialog open, says so under the field, and claims nothing about the device.
 *
 * Thirty-two characters typed by hand are exactly the transcription a safety number exists to
 * avoid (2026-10-26 review, F-19), so the number is also drawn as a QR code the other phone can
 * read, and where the platform has a camera sheet the dialog offers to scan theirs instead of
 * asking for the characters. The scanned text is compared exactly like typed text: it is untrusted
 * input, and the comparison — not the code — is what verifies.
 *
 * The number and the comparison live in the ViewModel ([ChatSecurityUi]); this only draws the
 * dialog and reports what was typed, so it has no crypto of its own to get wrong. The changed-key
 * flow uses the same field and scanner, rather than accepting an unverified key with one click.
 */
@Composable
internal fun SafetyNumberVerificationDialog(
    safetyNumber: String,
    isMismatch: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    onMismatch: () -> Unit,
    canScan: Boolean = false,
    onScan: () -> Unit = {},
    isKeyChange: Boolean = false,
    isVerified: Boolean = false,
) {
    // The server can replace a pending candidate while this dialog is open. Never keep input
    // collected for the previous key when displaying a different number.
    val enteredNumber = key(safetyNumber, isKeyChange) { rememberTextFieldState() }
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
        title = stringResource(
            if (isKeyChange) Res.string.chat_e2ee_key_changed_title else Res.string.chat_e2ee_verify_title,
        ),
        body = stringResource(
            when {
                isKeyChange -> Res.string.chat_e2ee_key_changed_body
                isVerified -> Res.string.chat_e2ee_verify_hint_verified
                else -> Res.string.chat_e2ee_verify_hint
            },
        ),
        icon = MetoIcons.Lock,
        tint = MetoSettingColors.Privacy,
        confirm = MetoDialogAction(
            text = stringResource(
                if (isKeyChange) Res.string.chat_e2ee_key_changed_accept else Res.string.chat_e2ee_verify_confirm,
            ),
            onClick = confirm,
            enabled = canConfirm,
        ),
        dismiss = MetoDialogAction(
            text = stringResource(
                if (isKeyChange) Res.string.chat_e2ee_key_changed_later else Res.string.chat_e2ee_verify_skip,
            ),
            onClick = onDismiss,
        ),
        // A mismatch is an explicit security event, including if a previously verified peer
        // now presents a different number. Scanning remains optional; the report is always shown.
        alternatives = listOfNotNull(
            MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_report_mismatch),
                onClick = onMismatch,
            ),
            if (canScan) MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_scan),
                onClick = onScan,
            ) else null,
        ),
    ) {
        MetoSectionCaption(
            title = stringResource(
                if (isKeyChange) Res.string.chat_e2ee_key_changed_caption else Res.string.chat_e2ee_verify_number_caption,
            ),
        )
        SafetyNumberBlock(safetyNumber)
        SafetyNumberQr(safetyNumber)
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
 * The same number as a QR code, so the other phone can read it instead of the user reading it out:
 * a symbol is one screen pointed at another, and nothing can be misheard or mistyped.
 *
 * The symbol encodes the number itself, not a key: it is exactly what is written above it, so
 * scanning it proves the same thing comparing it does. It is drawn once per number — the encode is
 * a pure function of the string.
 */
@Composable
internal fun SafetyNumberQr(safetyNumber: String) {
    val code = remember(safetyNumber) {
        val payload = safetyNumber.filter { char -> char.isLetterOrDigit() }.uppercase()
        if (payload.isEmpty()) null else runCatching { QrCodeEncoder.encode(payload) }.getOrNull()
    } ?: return
    val darkModules = remember(code) {
        buildList {
            for (y in 0 until code.size) {
                for (x in 0 until code.size) {
                    if (code[x, y]) add(y * code.size + x)
                }
            }
        }
    }
    MetoSectionCaption(title = stringResource(Res.string.chat_e2ee_verify_qr_caption))
    MetoQrCode(
        matrixSize = code.size,
        darkModules = darkModules,
        contentDescription = stringResource(Res.string.chat_e2ee_safety_number_qr_a11y),
        // Half the invite screen's size: this one sits under a number and a field, in a dialog.
        maxSize = MetoSpacing.qrCodeSize / 2,
    )
}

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
