@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.keyboard.tapToDismissKeyboardOn
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.OtpCodeValidator
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_code_label
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_code_supporting
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_email_label
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_email_supporting
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_resend
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_resend_cooldown
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_sheet_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_sheet_subtitle_no_email
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_sheet_title
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_submit
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Second-stage account deletion glass sheet (ADR 0036): requires the user to confirm their
 * signed-in account email address and enter the one-time verification code sent to that email
 * before executing the irreversible `delete_account` RPC.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileDeleteAccountSheet(
    sheet: ProfileSheet.DeleteAccount,
    accountEmail: String?,
    onAction: (ProfileAction) -> Unit,
) {
    val isBusyState = rememberUpdatedState(sheet.isDeleting || sheet.isResendingCode)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isBusyState.value || target != SheetValue.Hidden },
    )
    val emailState = rememberTextFieldState()
    val codeState = rememberTextFieldState()
    OnTextEdited(emailState) { onAction(ProfileAction.DeleteAccountEmailEdited) }
    OnTextEdited(codeState) { onAction(ProfileAction.DeleteAccountCodeEdited) }

    val hasRequiredInputs by remember {
        derivedStateOf {
            emailState.text.isNotBlank() &&
                codeState.text.length in OtpCodeValidator.MIN_LENGTH..OtpCodeValidator.MAX_LENGTH
        }
    }
    val canSubmit = hasRequiredInputs && !sheet.isDeleting && !sheet.isResendingCode
    val canResend = sheet.resendSecondsRemaining == 0 && !sheet.isResendingCode && !sheet.isDeleting
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val submit = {
        if (canSubmit) {
            dismissKeyboard()
            onAction(
                ProfileAction.ConfirmDeleteAccount(
                    email = emailState.text.toString(),
                    code = codeState.text.toString(),
                ),
            )
        }
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isBusyState.value) onAction(ProfileAction.SheetDismissed) },
        sheetState = sheetState,
    ) {
        ProfileDeleteAccountSheetContent(
            sheet = sheet,
            accountEmail = accountEmail,
            emailState = emailState,
            codeState = codeState,
            canSubmit = canSubmit,
            canResend = canResend,
            onResend = { onAction(ProfileAction.ResendDeleteAccountCode) },
            onSubmit = submit,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                // A tap under the fields puts the code's number pad away: it has no return key, and
                // the sheet has nothing to drag with.
                .tapToDismissKeyboardOn()
                .padding(horizontal = MetoSpacing.lg),
        )
    }
}

@Composable
internal fun ProfileDeleteAccountSheetContent(
    sheet: ProfileSheet.DeleteAccount,
    accountEmail: String?,
    emailState: androidx.compose.foundation.text.input.TextFieldState,
    codeState: androidx.compose.foundation.text.input.TextFieldState,
    canSubmit: Boolean,
    canResend: Boolean,
    onResend: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        val subtitle = accountEmail?.takeIf { it.isNotBlank() }?.let {
            stringResource(Res.string.profile_delete_account_sheet_subtitle, it)
        } ?: stringResource(Res.string.profile_delete_account_sheet_subtitle_no_email)

        ProfileSheetHeader(
            title = stringResource(Res.string.profile_delete_account_sheet_title),
            subtitle = subtitle,
        )
        MetoTextField(
            state = emailState,
            label = stringResource(Res.string.profile_delete_account_email_label),
            enabled = !sheet.isDeleting,
            focusedColor = MaterialTheme.colorScheme.error,
            errorText = sheet.emailError?.let { stringResource(it.message()) },
            supportingText = accountEmail?.takeIf { it.isNotBlank() }?.let {
                stringResource(Res.string.profile_delete_account_email_supporting, it)
            },
            leadingIcon = MetoIcons.Mail,
            contentType = ContentType.EmailAddress,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
            onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
            lineLimits = TextFieldLineLimits.SingleLine,
        )
        MetoTextField(
            state = codeState,
            label = stringResource(Res.string.profile_delete_account_code_label),
            enabled = !sheet.isDeleting,
            focusedColor = MaterialTheme.colorScheme.error,
            errorText = sheet.codeError?.let { stringResource(it.message()) },
            supportingText = stringResource(Res.string.profile_delete_account_code_supporting),
            leadingIcon = MetoIcons.Lock,
            contentType = ContentType.SmsOtpCode,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { if (canSubmit) onSubmit() else dismissKeyboard() },
            inputTransformation = DeleteAccountCodeInputTransformation,
            lineLimits = TextFieldLineLimits.SingleLine,
        )
        TextButton(
            onClick = onResend,
            enabled = canResend,
            modifier = Modifier.align(Alignment.End),
        ) {
            val resendLabel = if (sheet.resendSecondsRemaining > 0) {
                stringResource(Res.string.profile_delete_account_resend_cooldown, sheet.resendSecondsRemaining)
            } else {
                stringResource(Res.string.profile_delete_account_resend)
            }
            Text(text = resendLabel)
        }
        MetoPrimaryButton(
            text = stringResource(Res.string.profile_delete_account_submit),
            onClick = onSubmit,
            enabled = canSubmit,
            loading = sheet.isDeleting,
            isDestructive = true,
            icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
            modifier = Modifier.padding(top = MetoSpacing.xs, bottom = MetoSpacing.lg),
        )
    }
}

private val DeleteAccountCodeInputTransformation: InputTransformation = InputTransformation {
    val digits = asCharSequence().filter { it in '0'..'9' }.take(OtpCodeValidator.MAX_LENGTH)
    if (digits != asCharSequence()) {
        replace(0, length, digits)
    }
}
