@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.usecase.BackupKeysUseCase
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_password_label
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_password_placeholder
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_password_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_warning
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_confirm_password_label
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_confirm_password_placeholder
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_create_backup
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_passwords_dont_match
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Key backup setup screen (ADR 0048 §2.9).
 *
 * Asks for a backup password, seals this device's E2EE identity with it (PBKDF2-SHA256(600 000)
 * → AES-256-GCM, on the device) and stores the result on the user's account. Loss of the backup
 * password = loss of all E2EE history; the warning is shown before the user picks one.
 *
 * The keys and the sealing live in `core:crypto` and `BackupKeysUseCase`; this screen never
 * invents or sees key material.
 */
@Composable
internal fun KeyBackupSetupScreen(
    backupKeysUseCase: BackupKeysUseCase,
    onBackupComplete: () -> Unit,
) {
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var failed by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val canSubmit = password.isNotBlank() && password == confirmPassword

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(text = stringResource(Res.string.profile_e2ee_backup_title)) })
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
        ) {
            Text(
                text = stringResource(Res.string.profile_e2ee_backup_subtitle),
                style = MaterialTheme.typography.bodyLarge,
            )

            Text(
                text = stringResource(Res.string.profile_e2ee_backup_password_title),
                style = MaterialTheme.typography.titleMedium,
            )
            TextField(
                value = password,
                onValueChange = {
                    password = it
                    failed = false
                },
                label = { Text(text = stringResource(Res.string.profile_e2ee_backup_password_label)) },
                placeholder = {
                    Text(text = stringResource(Res.string.profile_e2ee_backup_password_placeholder))
                },
            )
            TextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                label = { Text(text = stringResource(Res.string.profile_e2ee_confirm_password_label)) },
                placeholder = {
                    Text(text = stringResource(Res.string.profile_e2ee_confirm_password_placeholder))
                },
            )

            if (!canSubmit && password.isNotBlank()) {
                Text(
                    text = stringResource(Res.string.profile_e2ee_passwords_dont_match),
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            TextButton(
                onClick = {
                    scope.launch {
                        // The use case encrypts the key bundle and stores it on the account.
                        val created = backupKeysUseCase(password) is AppResult.Success
                        failed = !created
                        if (created) onBackupComplete()
                    }
                },
                enabled = canSubmit,
            ) {
                Text(text = stringResource(Res.string.profile_e2ee_create_backup))
            }

            Text(
                text = stringResource(Res.string.profile_e2ee_backup_warning),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
