@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.Dialog
import androidx.compose.material3.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.domain.message.usecase.VerifySafetyNumberUseCase
import com.metoly.metochat.feature.chat.impl.resources.Res

/**
 * Safety-number verification dialog (ADR 0048 §2.2).
 *
 * Shown when the peer's device key is untrusted. The user compares the displayed safety number
 * with the peer (out-of-band, e.g. in person or voice call) and enters it to upgrade trust
 * from Unknown → Trusted.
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(confirmDismissOnClickOutside = false),
    ) {
        androidx.compose.material3.TextButton(
            onClick = onDismiss,
        ) {
            Text(text = Res.string.chat_e2ee_verify_close)
        }

        androidx.compose.material3.Text(
            text = Res.string.chat_e2ee_verify_title,
            style = MaterialTheme.typography.titleLarge,
        )

        Text(text = safetyNumber.chunked(4).joinToString(" "))

        TextField(
            value = enteredNumber,
            onValueChange = { enteredNumber = it },
            label = { Text(text = Res.string.chat_e2ee_verify_enter_number) },
            placeholder = { Text(text = Res.string.chat_e2ee_verify_number_placeholder) },
            singleLine = true,
        )

        androidx.compose.material3.TextButton(
            onClick = {
                val decision = verifySafetyNumberUseCase.verify(
                    deviceFingerprint = deviceFingerprint,
                    enteredSafetyNumber = enteredNumber,
                )
                onTrustDecision(decision)
            },
            enabled = enteredNumber.isNotBlank(),
        ) {
            Text(text = Res.string.chat_e2ee_verify_confirm)
        }

        TextButton(
            onClick = {
                onTrustDecision(TrustDecision.Untrusted)
                onDismiss()
            },
        ) {
            Text(text = Res.string.chat_e2ee_verify_skip)
        }
    }
}
