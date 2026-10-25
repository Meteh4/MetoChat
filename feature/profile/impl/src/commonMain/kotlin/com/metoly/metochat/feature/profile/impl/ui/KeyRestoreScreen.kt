@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.domain.message.usecase.RestoreKeysUseCase
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_action
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_no_backup
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_password_label
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_password_placeholder
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_wrong_password
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Key restore screen (ADR 0048 §2.9) — the other half of the backup.
 *
 * Opening the backup is what makes the encrypted history of this account readable again after a
 * reinstall or on a second device: the restored identity is the key the stored ciphertexts were
 * sealed for. The password is only ever used on the device (PBKDF2-SHA256(600 000) → AES-256-GCM
 * in `core:crypto`); the server hands back opaque ciphertext and cannot help or hinder here.
 *
 * The restored key is published to the key directory by [RestoreKeysUseCase], so peers start
 * sealing for it immediately.
 */
@Composable
internal fun KeyRestoreScreen(
    restoreKeysUseCase: RestoreKeysUseCase,
    onRestored: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var password by rememberSaveable { mutableStateOf("") }
    var failure by rememberSaveable { mutableStateOf<KeyBackupError?>(null) }
    var isRestoring by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Surface(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(Res.string.profile_e2ee_restore_subtitle),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextField(
                value = password,
                onValueChange = {
                    password = it
                    failure = null
                },
                label = { Text(text = stringResource(Res.string.profile_e2ee_restore_password_label)) },
                placeholder = {
                    Text(text = stringResource(Res.string.profile_e2ee_restore_password_placeholder))
                },
                singleLine = true,
            )

            failure?.let { error ->
                Text(
                    text = when (error) {
                        KeyBackupError.NoBackupFound ->
                            stringResource(Res.string.profile_e2ee_restore_no_backup)
                        // A wrong password, a damaged bundle and a network failure all end in the
                        // same place: the restore did not happen and the user can try again.
                        else -> stringResource(Res.string.profile_e2ee_restore_wrong_password)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            TextButton(
                onClick = {
                    if (isRestoring) return@TextButton
                    scope.launch {
                        isRestoring = true
                        val result = restoreKeysUseCase(password)
                        isRestoring = false
                        when (result) {
                            is AppResult.Success -> onRestored()
                            is AppResult.Failure -> failure = result.error
                        }
                    }
                },
                enabled = password.isNotBlank() && !isRestoring,
            ) {
                Text(text = stringResource(Res.string.profile_e2ee_restore_action))
            }
        }
    }
}
