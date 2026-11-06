@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.keyboard.tapToDismissKeyboardOn
import com.metoly.metochat.core.designsystem.component.MetoPasswordField
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.usecase.RestoreKeysUseCase
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_action
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_no_backup
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_password_label
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_warning
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_wrong_password
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Key restore, as a glass sheet (ADR 0048 §2.9) — the other half of the backup.
 *
 * Opening the backup is what makes the encrypted history of this account readable again after a
 * reinstall or on a second device: the restored identity is the key the stored ciphertexts were
 * sealed for. The password is only ever used on the device (PBKDF2-SHA256(600 000) → AES-256-GCM
 * in `core:crypto`); the server hands back opaque ciphertext and cannot help or hinder here.
 *
 * Restoring *replaces* the identity this device has now, which is worth saying before the tap: the
 * messages sealed for the current key do not open with the restored one. The restored key is
 * published to the key directory by [RestoreKeysUseCase], so peers seal for it immediately.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KeyRestoreSheet(
    restoreKeysUseCase: RestoreKeysUseCase,
    onRestored: () -> Unit,
    onDismiss: () -> Unit,
) {
    var isRestoring by rememberSaveable { mutableStateOf(false) }
    // What to say, not the error object: a `KeyBackupError.Unexpected` carries a throwable, which
    // `rememberSaveable` cannot keep across a rotation.
    var failure by rememberSaveable { mutableStateOf<RestoreFailureUi?>(null) }
    val isRestoringState = rememberUpdatedState(isRestoring)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isRestoringState.value || target != SheetValue.Hidden },
    )
    val passwordState = rememberTextFieldState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()

    val submit = {
        if (passwordState.text.isNotEmpty() && !isRestoring) {
            dismissKeyboard()
            failure = null
            isRestoring = true
            scope.launch {
                when (val result = restoreKeysUseCase(passwordState.text.toString())) {
                    is AppResult.Success -> onRestored()
                    is AppResult.Failure -> failure = result.error.toUi()
                }
                isRestoring = false
            }
        }
        Unit
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isRestoring) onDismiss() },
        sheetState = sheetState,
    ) {
        KeyRestoreSheetContent(
            passwordState = passwordState,
            isRestoring = isRestoring,
            failure = failure,
            onDismissFailure = { failure = null },
            onSubmit = submit,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                // A tap under the password field puts the keyboard away.
                .tapToDismissKeyboardOn()
                .padding(horizontal = MetoSpacing.lg),
        )
    }
}

@Composable
internal fun KeyRestoreSheetContent(
    passwordState: TextFieldState,
    isRestoring: Boolean,
    failure: RestoreFailureUi?,
    onDismissFailure: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        KeySheetHeader(
            icon = MetoIcons.History,
            title = stringResource(Res.string.profile_e2ee_restore_title),
            subtitle = stringResource(Res.string.profile_e2ee_restore_subtitle),
        )
        MetoPasswordField(
            state = passwordState,
            label = stringResource(Res.string.profile_e2ee_restore_password_label),
            enabled = !isRestoring,
            focusedColor = ProfileSectionColors.Security,
            focusedContentColor = ProfileSectionColors.readableOnSurface(ProfileSectionColors.Security),
            isNewPassword = false,
            imeAction = ImeAction.Done,
            onKeyboardAction = { onSubmit() },
        )
        // A wrong password, a damaged bundle and a network failure all end in the same place: the
        // restore did not happen and the user can try again. Only "there is no backup" says
        // something a retry cannot fix.
        failure?.let { error ->
            MetoErrorBanner(
                message = when (error) {
                    RestoreFailureUi.NoBackup -> stringResource(Res.string.profile_e2ee_restore_no_backup)
                    RestoreFailureUi.WrongPassword -> stringResource(Res.string.profile_e2ee_restore_wrong_password)
                    RestoreFailureUi.Failed -> stringResource(Res.string.profile_e2ee_restore_failed)
                },
                onDismiss = onDismissFailure,
            )
        }
        KeySheetNotice(text = stringResource(Res.string.profile_e2ee_restore_warning))
        MetoPrimaryButton(
            text = stringResource(Res.string.profile_e2ee_restore_action),
            onClick = onSubmit,
            enabled = passwordState.text.isNotEmpty(),
            loading = isRestoring,
            icon = { Icon(painter = painterResource(MetoIcons.History), contentDescription = null) },
            modifier = Modifier.padding(top = MetoSpacing.xs, bottom = MetoSpacing.lg),
        )
    }
}

/** The three things a failed restore can mean to the user; see [KeyRestoreSheet]. */
internal enum class RestoreFailureUi {
    NoBackup,
    WrongPassword,
    Failed,
}

private fun KeyBackupError.toUi(): RestoreFailureUi = when (this) {
    KeyBackupError.NoBackupFound -> RestoreFailureUi.NoBackup
    // A wrong password, a damaged bundle and a lost identity are the same sentence to the user.
    KeyBackupError.WrongPassword,
    KeyBackupError.RestoreFailed,
    -> RestoreFailureUi.WrongPassword
    KeyBackupError.BackupFailed,
    is KeyBackupError.Unexpected,
    -> RestoreFailureUi.Failed
}
