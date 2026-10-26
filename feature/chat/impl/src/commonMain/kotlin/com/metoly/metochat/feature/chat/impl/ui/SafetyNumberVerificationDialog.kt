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
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_enter_number
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_number_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_skip
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_title
import org.jetbrains.compose.resources.stringResource

/** How many characters of the safety number are read together, as the number is shown. */
private const val NUMBER_GROUP = 4

/**
 * Safety-number verification dialog (ADR 0048 §2.2).
 *
 * Shows the number this device and the peer's share — the same string on both screens — and asks
 * the user to read the other person's off their screen and type it. A match is recorded as
 * verification, which is what turns trust-on-first-use into a number the user actually checked;
 * a mismatch keeps the dialog open and says so, without claiming anything about the device.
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
    var enteredNumber by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(text = stringResource(Res.string.chat_e2ee_verify_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(
                    text = safetyNumber.chunked(NUMBER_GROUP).joinToString(" "),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(Res.string.chat_e2ee_verify_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                TextField(
                    value = enteredNumber,
                    onValueChange = { enteredNumber = it },
                    label = { Text(text = stringResource(Res.string.chat_e2ee_verify_enter_number)) },
                    placeholder = {
                        Text(text = stringResource(Res.string.chat_e2ee_verify_number_placeholder))
                    },
                    singleLine = true,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (isMismatch) {
                    Text(
                        text = stringResource(Res.string.chat_e2ee_verify_mismatch),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(enteredNumber) },
                enabled = enteredNumber.isNotBlank(),
            ) {
                Text(text = stringResource(Res.string.chat_e2ee_verify_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(Res.string.chat_e2ee_verify_skip))
            }
        },
    )
}
