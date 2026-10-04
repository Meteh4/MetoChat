package com.metoly.metochat.feature.auth.impl.ui.forgotpassword

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_send_code
import com.metoly.metochat.feature.auth.impl.resources.auth_field_email
import com.metoly.metochat.feature.auth.impl.resources.auth_forgot_subtitle
import com.metoly.metochat.feature.auth.impl.resources.auth_forgot_title
import com.metoly.metochat.feature.auth.impl.ui.component.AuthHeader
import com.metoly.metochat.feature.auth.impl.ui.component.AuthScaffold
import com.metoly.metochat.feature.auth.impl.ui.component.ObserveAsEvents
import com.metoly.metochat.feature.auth.impl.ui.component.OnTextEdited
import com.metoly.metochat.feature.auth.impl.ui.component.message
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun ForgotPasswordDestination(
    onNavigateBack: () -> Unit,
    onNavigateToResetPassword: (email: String) -> Unit,
    viewModel: ForgotPasswordViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is ForgotPasswordEffect.NavigateToResetPassword -> onNavigateToResetPassword(effect.email)
        }
    }
    ForgotPasswordScreen(state = state, onAction = viewModel::onAction, onNavigateBack = onNavigateBack)
}

@Composable
internal fun ForgotPasswordScreen(
    state: ForgotPasswordUiState,
    onAction: (ForgotPasswordAction) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val emailState = rememberTextFieldState()
    val focusManager = LocalFocusManager.current
    val submit = {
        focusManager.clearFocus()
        onAction(ForgotPasswordAction.Submit(emailState.text.toString()))
    }
    OnTextEdited(emailState) { onAction(ForgotPasswordAction.EmailEdited) }

    AuthScaffold(modifier = modifier, onBack = onNavigateBack) {
        AuthHeader(
            title = stringResource(Res.string.auth_forgot_title),
            subtitle = stringResource(Res.string.auth_forgot_subtitle),
        )

        state.error?.let { error ->
            MetoErrorBanner(message = error.message(), onDismiss = { onAction(ForgotPasswordAction.ErrorDismissed) })
        }

        MetoTextField(
            state = emailState,
            label = stringResource(Res.string.auth_field_email),
            enabled = !state.isSubmitting,
            errorText = state.emailError?.message(),
            leadingIcon = MetoIcons.Mail,
            contentType = ContentType.EmailAddress + ContentType.Username,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Send,
                autoCorrectEnabled = false,
            ),
            onKeyboardAction = { submit() },
        )

        MetoPrimaryButton(
            text = stringResource(Res.string.auth_action_send_code),
            onClick = submit,
            loading = state.isSubmitting,
        )
    }
}
