@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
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
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_safety_number_qr_a11y
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_close
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_enter_number
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint_rejected
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint_unidentified
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint_verified
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_open
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_mark_compared
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_number_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_qr_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_report_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_scan
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_title
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_safety_number_qr_a11y
import org.jetbrains.compose.resources.stringResource

/**
 * Optional security details, not a prerequisite to sending. The current safety number and QR
 * remain accessible, but entering this device's own number is never a first-contact task.
 *
 * The user may attest to having compared both screens on a separate trusted channel; the domain
 * rechecks the peer and the pinned key before storing that local assertion. A reported mismatch
 * is an exception: it stays blocked and requires the other person's full number or a QR scan.
 * A changed key has its own strictly gated dialog, [PeerKeyChangedDialog].
 */
@Composable
internal fun SafetyNumberVerificationDialog(
    safetyNumber: String,
    isMismatch: Boolean,
    isVerified: Boolean,
    isPeerIdentified: Boolean,
    onCompared: (String) -> Unit,
    onPeerNumber: (String) -> Unit,
    onDismiss: () -> Unit,
    onMismatch: () -> Unit,
    canScan: Boolean = false,
    onScan: () -> Unit = {},
    onOpenMlsComparisons: () -> Unit = {},
) {
    val peerNumber = if (isMismatch && isPeerIdentified) rememberPeerNumber(safetyNumber) else null
    val confirmPeerNumber = {
        if (peerNumber != null && isCompletePeerNumber(safetyNumber, peerNumber)) {
            onPeerNumber(peerNumber.text.toString())
        }
    }
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_e2ee_verify_title),
        body = stringResource(
            when {
                !isPeerIdentified -> Res.string.chat_e2ee_verify_hint_unidentified
                isMismatch -> Res.string.chat_e2ee_verify_hint_rejected
                isVerified -> Res.string.chat_e2ee_verify_hint_verified
                else -> Res.string.chat_e2ee_verify_hint
            },
        ),
        icon = MetoIcons.Lock,
        tint = MetoSettingColors.Privacy,
        confirm = when {
            !isPeerIdentified -> null
            peerNumber != null -> MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_confirm),
                onClick = confirmPeerNumber,
                enabled = isCompletePeerNumber(safetyNumber, peerNumber),
            )
            isVerified -> null
            else -> MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_mark_compared),
                onClick = { onCompared(safetyNumber) },
            )
        },
        dismiss = MetoDialogAction(
            text = stringResource(Res.string.chat_e2ee_verify_close),
            onClick = onDismiss,
        ),
        alternatives = listOfNotNull(
            MetoDialogAction(
                text = stringResource(Res.string.chat_mls_comparison_open),
                onClick = onOpenMlsComparisons,
            ),
            if (canScan && isPeerIdentified) MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_scan),
                onClick = onScan,
            ) else null,
            if (isPeerIdentified && !isMismatch) MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_report_mismatch),
                onClick = onMismatch,
            ) else null,
        ),
    ) {
        MetoSectionCaption(title = stringResource(Res.string.chat_e2ee_verify_number_caption))
        SafetyNumberBlock(safetyNumber)
        SafetyNumberQr(safetyNumber)
        if (peerNumber != null) {
            PeerSafetyNumberField(
                state = peerNumber,
                safetyNumber = safetyNumber,
                isMismatch = isMismatch,
                onConfirm = confirmPeerNumber,
            )
        }
    }
}

/**
 * The same number as a QR code, so the other phone can read it instead of the user reading it out.
 * It encodes the number, not a private key. Scanning checks equality, not the physical source of
 * the QR: the user must scan the peer's own screen, not a code copied from this chat.
 */
@Composable
internal fun SafetyNumberQr(safetyNumber: String, isMls: Boolean = false) {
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
        contentDescription = stringResource(
            if (isMls) Res.string.chat_mls_safety_number_qr_a11y else Res.string.chat_e2ee_safety_number_qr_a11y,
        ),
        maxSize = MetoSpacing.qrCodeSize / 2,
    )
}

/** Keep a new peer entry separate from a previous key's number or a previous dialog. */
@Composable
internal fun rememberPeerNumber(safetyNumber: String): TextFieldState =
    key(safetyNumber) { rememberTextFieldState() }

/** Partial numbers must never enable a changed-key or rejected-key confirmation. */
internal fun isCompletePeerNumber(safetyNumber: String, state: TextFieldState): Boolean {
    val required = safetyNumber.count { it.isLetterOrDigit() }
    return required > 0 && state.text.count { it.isLetterOrDigit() } >= required
}

/** A full number *from the other person's screen*, used only for an actual security exception. */
@Composable
internal fun PeerSafetyNumberField(
    state: TextFieldState,
    safetyNumber: String,
    isMismatch: Boolean,
    onConfirm: () -> Unit,
) {
    val required = remember(safetyNumber) { safetyNumber.count { it.isLetterOrDigit() } }
    val inputTransformation = remember(required) { SafetyNumberInputTransformation(required) }
    MetoTextField(
        state = state,
        label = stringResource(Res.string.chat_e2ee_verify_enter_number),
        errorText = if (isMismatch) stringResource(Res.string.chat_e2ee_verify_mismatch) else null,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
            autoCorrectEnabled = false,
        ),
        onKeyboardAction = { onConfirm() },
        inputTransformation = inputTransformation,
    )
}

/** Normalize the hexadecimal peer code while keeping the cursor stable when nothing changes. */
private class SafetyNumberInputTransformation(private val maxCharacters: Int) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val current = asCharSequence().toString()
        val normalized = current.filter { it.isSafetyNumberCharacter() }.uppercase().take(maxCharacters)
        if (normalized == current) return
        replace(0, length, normalized)
    }
}

private fun Char.isSafetyNumberCharacter(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
