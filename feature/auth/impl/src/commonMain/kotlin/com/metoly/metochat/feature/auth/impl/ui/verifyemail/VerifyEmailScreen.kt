package com.metoly.metochat.feature.auth.impl.ui.verifyemail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_verify
import com.metoly.metochat.feature.auth.impl.resources.auth_code_resent
import com.metoly.metochat.feature.auth.impl.resources.auth_field_code
import com.metoly.metochat.feature.auth.impl.resources.auth_verify_subtitle
import com.metoly.metochat.feature.auth.impl.resources.auth_verify_subtitle_unconfirmed
import com.metoly.metochat.feature.auth.impl.resources.auth_verify_title
import com.metoly.metochat.feature.auth.impl.ui.component.AuthHeader
import com.metoly.metochat.feature.auth.impl.ui.component.AuthScaffold
import com.metoly.metochat.feature.auth.impl.ui.component.OnTextEdited
import com.metoly.metochat.feature.auth.impl.ui.component.OtpCodeField
import com.metoly.metochat.feature.auth.impl.ui.component.ResendCodeButton
import com.metoly.metochat.feature.auth.impl.ui.component.message
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun VerifyEmailDestination(
    email: String,
    codeJustSent: Boolean,
    onNavigateBack: () -> Unit,
    viewModel: VerifyEmailViewModel = koinViewModel { parametersOf(email, codeJustSent) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    VerifyEmailScreen(state = state, onAction = viewModel::onAction, onNavigateBack = onNavigateBack)
}

@Composable
internal fun VerifyEmailScreen(
    state: VerifyEmailUiState,
    onAction: (VerifyEmailAction) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val codeState = rememberTextFieldState()
    val focusManager = LocalFocusManager.current
    val submit = {
        focusManager.clearFocus()
        onAction(VerifyEmailAction.Submit(codeState.text.toString()))
    }
    OnTextEdited(codeState) { onAction(VerifyEmailAction.CodeEdited) }

    // An invalid code is shown on the field itself; everything else goes to the banner.
    val codeErrorText = state.codeError?.message()
        ?: state.error?.takeIf { it == AuthError.InvalidOrExpiredCode }?.message()
    val bannerError = state.error?.takeIf { it != AuthError.InvalidOrExpiredCode }

    AuthScaffold(modifier = modifier, onBack = onNavigateBack) {
        AuthHeader(
            title = stringResource(Res.string.auth_verify_title),
            subtitle = if (state.codeJustSent || state.codeResent) {
                stringResource(Res.string.auth_verify_subtitle, state.email)
            } else {
                stringResource(Res.string.auth_verify_subtitle_unconfirmed, state.email)
            },
        )

        bannerError?.let { error ->
            MetoErrorBanner(message = error.message(), onDismiss = { onAction(VerifyEmailAction.ErrorDismissed) })
        }

        OtpCodeField(
            state = codeState,
            label = stringResource(Res.string.auth_field_code),
            enabled = !state.isSubmitting,
            errorText = codeErrorText,
            supportingText = if (state.codeResent) stringResource(Res.string.auth_code_resent) else null,
            imeAction = ImeAction.Done,
            onKeyboardAction = { submit() },
        )

        MetoPrimaryButton(
            text = stringResource(Res.string.auth_action_verify),
            onClick = submit,
            loading = state.isSubmitting,
        )

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ResendCodeButton(
                cooldownSeconds = state.resendCooldownSeconds,
                isResending = state.isResending,
                enabled = !state.isSubmitting,
                onClick = { onAction(VerifyEmailAction.ResendClicked) },
            )
        }
    }
}
