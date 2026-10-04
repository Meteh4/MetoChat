package com.metoly.metochat.feature.auth.impl.ui.resetpassword

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoPasswordField
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.PasswordPolicy
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_cancel
import com.metoly.metochat.feature.auth.impl.resources.auth_action_reset_password
import com.metoly.metochat.feature.auth.impl.resources.auth_code_resent
import com.metoly.metochat.feature.auth.impl.resources.auth_field_code
import com.metoly.metochat.feature.auth.impl.resources.auth_field_confirm_password
import com.metoly.metochat.feature.auth.impl.resources.auth_field_new_password
import com.metoly.metochat.feature.auth.impl.resources.auth_reset_code_verified
import com.metoly.metochat.feature.auth.impl.resources.auth_reset_subtitle
import com.metoly.metochat.feature.auth.impl.resources.auth_reset_title
import com.metoly.metochat.feature.auth.impl.ui.component.AuthHeader
import com.metoly.metochat.feature.auth.impl.ui.component.AuthScaffold
import com.metoly.metochat.feature.auth.impl.ui.component.OnTextEdited
import com.metoly.metochat.feature.auth.impl.ui.component.OtpCodeField
import com.metoly.metochat.feature.auth.impl.ui.component.PasswordRequirements
import com.metoly.metochat.feature.auth.impl.ui.component.ResendCodeButton
import com.metoly.metochat.feature.auth.impl.ui.component.message
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Leaving this destination (back / cancel) pops it; the ViewModel then discards any half-finished
 * recovery session (see [ResetPasswordViewModel.onCleared]).
 */
@Composable
internal fun ResetPasswordDestination(
    email: String,
    onNavigateBack: () -> Unit,
    viewModel: ResetPasswordViewModel = koinViewModel { parametersOf(email) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ResetPasswordScreen(state = state, onAction = viewModel::onAction, onNavigateBack = onNavigateBack)
}

@Composable
internal fun ResetPasswordScreen(
    state: ResetPasswordUiState,
    onAction: (ResetPasswordAction) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val codeState = rememberTextFieldState()
    val passwordState = remember { TextFieldState() }
    val confirmPasswordState = remember { TextFieldState() }
    val passwordChecks by remember {
        derivedStateOf { PasswordPolicy.check(passwordState.text.toString()) }
    }
    val focusManager = LocalFocusManager.current
    val submit = {
        focusManager.clearFocus()
        onAction(
            ResetPasswordAction.Submit(
                code = codeState.text.toString(),
                password = passwordState.text.toString(),
                confirmPassword = confirmPasswordState.text.toString(),
            ),
        )
    }
    OnTextEdited(codeState) { onAction(ResetPasswordAction.CodeEdited) }
    OnTextEdited(passwordState) { onAction(ResetPasswordAction.PasswordEdited) }
    OnTextEdited(confirmPasswordState) { onAction(ResetPasswordAction.ConfirmPasswordEdited) }

    val codeErrorText = state.codeError?.message()
        ?: state.error?.takeIf { it == AuthError.InvalidOrExpiredCode }?.message()
    val bannerError = state.error?.takeIf { it != AuthError.InvalidOrExpiredCode }

    AuthScaffold(modifier = modifier, onBack = onNavigateBack) {
        AuthHeader(
            title = stringResource(Res.string.auth_reset_title),
            subtitle = if (state.codeVerified) {
                stringResource(Res.string.auth_reset_code_verified)
            } else {
                stringResource(Res.string.auth_reset_subtitle, state.email)
            },
        )

        bannerError?.let { error ->
            MetoErrorBanner(message = error.message(), onDismiss = { onAction(ResetPasswordAction.ErrorDismissed) })
        }

        Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
            if (!state.codeVerified) {
                OtpCodeField(
                    state = codeState,
                    label = stringResource(Res.string.auth_field_code),
                    enabled = !state.isSubmitting,
                    errorText = codeErrorText,
                    supportingText = if (state.codeResent) stringResource(Res.string.auth_code_resent) else null,
                    imeAction = ImeAction.Next,
                    onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
                )
            }
            MetoPasswordField(
                state = passwordState,
                label = stringResource(Res.string.auth_field_new_password),
                enabled = !state.isSubmitting,
                errorText = state.passwordError?.message(),
                isNewPassword = true,
                imeAction = ImeAction.Next,
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            PasswordRequirements(checks = passwordChecks)
            MetoPasswordField(
                state = confirmPasswordState,
                label = stringResource(Res.string.auth_field_confirm_password),
                enabled = !state.isSubmitting,
                errorText = state.confirmPasswordError?.message(),
                isNewPassword = true,
                imeAction = ImeAction.Done,
                onKeyboardAction = { submit() },
            )
        }

        MetoPrimaryButton(
            text = stringResource(Res.string.auth_action_reset_password),
            onClick = submit,
            loading = state.isSubmitting,
        )

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (state.codeVerified) {
                TextButton(onClick = onNavigateBack, enabled = !state.isSubmitting) {
                    Text(
                        text = stringResource(Res.string.auth_action_cancel),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                ResendCodeButton(
                    cooldownSeconds = state.resendCooldownSeconds,
                    isResending = state.isResending,
                    enabled = !state.isSubmitting,
                    onClick = { onAction(ResetPasswordAction.ResendClicked) },
                )
            }
        }
    }
}
