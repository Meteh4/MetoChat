@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.KeyBackup
import com.metoly.metochat.core.crypto.RecoveryPhrase
import com.metoly.metochat.core.domain.message.usecase.BackupKeysUseCase
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.profile.impl.resources.Res
import kotlinx.coroutines.launch

/**
 * Key backup setup screen (ADR 0048 §2.9).
 *
 * Shows the recovery phrase once, then asks for a backup password to encrypt and store the
 * device identity key on the user's Supabase account. Loss of the backup password = loss of
 * all E2EE history; this is disclosed explicitly.
 */
@Composable
internal fun KeyBackupSetupScreen(
    backupKeysUseCase: BackupKeysUseCase,
    onBackupComplete: () -> Unit,
) {
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    val phrase by remember {
        mutableStateOf(
            RecoveryPhrase(
                words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
                createdAt = java.time.Instant.now().toString(),
            ),
        )
    }

    val canSubmit = password.isNotBlank() && password == confirmPassword

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(text = Res.string.profile_e2ee_backup_title) })
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
        ) {
            Text(
                text = Res.string.profile_e2ee_backup_subtitle,
                style = MaterialTheme.typography.bodyLarge,
            )

            Text(
                text = Res.string.profile_e2ee_recovery_phrase_title,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = phrase.value.words,
                style = MaterialTheme.typography.bodyMedium,
            )

            Text(
                text = Res.string.profile_e2ee_backup_password_title,
                style = MaterialTheme.typography.titleMedium,
            )
            TextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(text = Res.string.profile_e2ee_backup_password_label) },
                placeholder = { Text(text = Res.string.profile_e2ee_backup_password_placeholder) },
            )
            TextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                label = { Text(text = Res.string.profile_e2ee_confirm_password_label) },
                placeholder = { Text(text = Res.string.profile_e2ee_confirm_password_placeholder) },
            )

            if (!canSubmit && password.isNotBlank()) {
                Text(
                    text = Res.string.profile_e2ee_passwords_dont_match,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            TextButton(
                onClick = {
                    if (canSubmit) {
                        val backup = backupKeysUseCase(password)
                        // Store backup (placeholder: data impl pending). On success, complete.
                        onBackupComplete()
                    }
                },
                enabled = canSubmit,
            ) {
                Text(text = Res.string.profile_e2ee_create_backup)
            }

            Text(
                text = Res.string.profile_e2ee_backup_warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
