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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.keyboard.tapToDismissKeyboardOn
import com.metoly.metochat.core.designsystem.component.MetoPasswordField
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.usecase.BackupKeysUseCase
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_offline_warning
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_password_label
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_password_placeholder
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_warning
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_confirm_password_label
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_create_backup
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_passwords_dont_match
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Key backup setup, as a glass sheet (ADR 0048 §2.9).
 *
 * Asks for a backup password, seals this device's E2EE identity with it (PBKDF2-SHA256(600 000)
 * → AES-256-GCM, on the device) and stores the result on the user's account. Loss of the backup
 * password = loss of all E2EE history, so the warning sits above the button that commits to it,
 * not under it.
 *
 * The keys and the sealing live in `core:crypto` and [BackupKeysUseCase]; this sheet never invents
 * or sees key material. It follows the profile's other sheets — one glass surface, a disc header,
 * design-system fields and one primary action — instead of a full-screen form.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KeyBackupSheet(
    backupKeysUseCase: BackupKeysUseCase,
    onBackupComplete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var isSaving by rememberSaveable { mutableStateOf(false) }
    var didFail by rememberSaveable { mutableStateOf(false) }
    val isSavingState = rememberUpdatedState(isSaving)
    // Dismissing mid-save would leave the user without the password they just entered and without
    // knowing whether the backup was written.
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isSavingState.value || target != SheetValue.Hidden },
    )
    val passwordState = rememberTextFieldState()
    val confirmState = rememberTextFieldState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val focusManager = LocalFocusManager.current

    val canSubmit by remember {
        derivedStateOf {
            val password = passwordState.text
            password.length >= MIN_BACKUP_PASSWORD_LENGTH && confirmState.text.contentEquals(password)
        }
    }
    val submit = {
        if (canSubmit && !isSaving) {
            dismissKeyboard()
            focusManager.clearFocus()
            didFail = false
            isSaving = true
            scope.launch {
                // The use case seals the bundle and stores it on the account; only a stored backup
                // counts as done.
                val created = backupKeysUseCase(passwordState.text.toString()) is AppResult.Success
                isSaving = false
                if (created) onBackupComplete() else didFail = true
            }
        }
        Unit
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        sheetState = sheetState,
    ) {
        KeyBackupSheetContent(
            passwordState = passwordState,
            confirmState = confirmState,
            canSubmit = canSubmit,
            isSaving = isSaving,
            didFail = didFail,
            onDismissFailure = { didFail = false },
            onSubmit = submit,
            onMoveToConfirm = { focusManager.moveFocus(FocusDirection.Down) },
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                // A tap under the two password fields puts the keyboard away.
                .tapToDismissKeyboardOn()
                .padding(horizontal = MetoSpacing.lg),
        )
    }
}

@Composable
internal fun KeyBackupSheetContent(
    passwordState: TextFieldState,
    confirmState: TextFieldState,
    canSubmit: Boolean,
    isSaving: Boolean,
    didFail: Boolean,
    onDismissFailure: () -> Unit,
    onSubmit: () -> Unit,
    onMoveToConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    // Nothing above the first character yet: an error before the user typed anything would be noise.
    val showsMismatch = confirmState.text.isNotEmpty() && !confirmState.text.contentEquals(passwordState.text)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        KeySheetHeader(
            icon = MetoIcons.Lock,
            title = stringResource(Res.string.profile_e2ee_backup_title),
            subtitle = stringResource(Res.string.profile_e2ee_backup_subtitle),
        )
        MetoPasswordField(
            state = passwordState,
            label = stringResource(Res.string.profile_e2ee_backup_password_label),
            enabled = !isSaving,
            focusedColor = ProfileSectionColors.Security,
            focusedContentColor = ProfileSectionColors.readableOnSurface(ProfileSectionColors.Security),
            supportingText = stringResource(Res.string.profile_e2ee_backup_password_placeholder),
            isNewPassword = true,
            imeAction = ImeAction.Next,
            onKeyboardAction = { onMoveToConfirm() },
        )
        MetoPasswordField(
            state = confirmState,
            label = stringResource(Res.string.profile_e2ee_confirm_password_label),
            enabled = !isSaving,
            focusedColor = ProfileSectionColors.Security,
            focusedContentColor = ProfileSectionColors.readableOnSurface(ProfileSectionColors.Security),
            errorText = stringResource(Res.string.profile_e2ee_passwords_dont_match).takeIf { showsMismatch },
            isNewPassword = true,
            imeAction = ImeAction.Done,
            onKeyboardAction = { if (canSubmit) onSubmit() else dismissKeyboard() },
        )
        KeySheetNotice(text = stringResource(Res.string.profile_e2ee_backup_warning))
        // The blob sits on the server and can be attacked offline: the password is the only thing
        // between a copy of it and the history, so the sheet says so before one is chosen.
        KeySheetNotice(text = stringResource(Res.string.profile_e2ee_backup_offline_warning))
        if (didFail) {
            MetoErrorBanner(
                message = stringResource(Res.string.profile_e2ee_backup_failed),
                onDismiss = onDismissFailure,
            )
        }
        MetoPrimaryButton(
            text = stringResource(Res.string.profile_e2ee_create_backup),
            onClick = onSubmit,
            enabled = canSubmit,
            loading = isSaving,
            icon = { Icon(painter = painterResource(MetoIcons.Lock), contentDescription = null) },
            modifier = Modifier.padding(top = MetoSpacing.xs, bottom = MetoSpacing.lg),
        )
    }
}

/**
 * Mirrors `BackupKeysUseCase`'s own minimum, so the button is never enabled for a rejected password.
 * Twelve characters, because this is the only thing standing between a copy of the backup and the
 * message history it opens.
 */
private const val MIN_BACKUP_PASSWORD_LENGTH = 12
