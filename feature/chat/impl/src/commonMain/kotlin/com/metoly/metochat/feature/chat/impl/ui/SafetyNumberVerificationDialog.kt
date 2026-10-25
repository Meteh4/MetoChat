@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.domain.message.usecase.VerifySafetyNumberUseCase
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_enter_number
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_number_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_skip
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_title
import org.jetbrains.compose.resources.stringResource

/**
 * Safety-number verification dialog (ADR 0048 §2.2).
 *
 * Shown when the peer's device key is untrusted. The user compares the displayed safety number
 * with the peer (out-of-band, e.g. in person or on a call) and enters it to upgrade trust from
 * Unknown to Trusted.
 */
@Composable
internal fun SafetyNumberVerificationDialog(
    deviceFingerprint: DeviceFingerprint,
    onTrustDecision: (TrustDecision) -> Unit,
    onDismiss: () -> Unit,
    verifySafetyNumberUseCase: VerifySafetyNumberUseCase,
) {
    var enteredNumber by rememberSaveable { mutableStateOf("") }

    val safetyNumber = deviceFingerprint.fingerprint.take(16)

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(text = stringResource(Res.string.chat_e2ee_verify_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(
                    text = safetyNumber.chunked(4).joinToString(" "),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextField(
                    value = enteredNumber,
                    onValueChange = { enteredNumber = it },
                    label = { Text(text = stringResource(Res.string.chat_e2ee_verify_enter_number)) },
                    placeholder = {
                        Text(text = stringResource(Res.string.chat_e2ee_verify_number_placeholder))
                    },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val decision = verifySafetyNumberUseCase.verify(
                        deviceFingerprint = deviceFingerprint,
                        enteredSafetyNumber = enteredNumber,
                    )
                    onTrustDecision(decision)
                },
                enabled = enteredNumber.isNotBlank(),
            ) {
                Text(text = stringResource(Res.string.chat_e2ee_verify_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onTrustDecision(TrustDecision.Untrusted)
                    onDismiss()
                },
            ) {
                Text(text = stringResource(Res.string.chat_e2ee_verify_skip))
            }
        },
    )
}
