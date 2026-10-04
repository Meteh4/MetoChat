package com.metoly.metochat.feature.auth.impl.ui.signin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoPasswordField
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_forgot_password
import com.metoly.metochat.feature.auth.impl.resources.auth_action_go_to_sign_up
import com.metoly.metochat.feature.auth.impl.resources.auth_action_sign_in
import com.metoly.metochat.feature.auth.impl.resources.auth_field_email
import com.metoly.metochat.feature.auth.impl.resources.auth_field_password
import com.metoly.metochat.feature.auth.impl.resources.auth_prompt_no_account
import com.metoly.metochat.feature.auth.impl.resources.auth_sign_in_subtitle
import com.metoly.metochat.feature.auth.impl.resources.auth_sign_in_title
import com.metoly.metochat.feature.auth.impl.ui.component.AuthHeader
import com.metoly.metochat.feature.auth.impl.ui.component.AuthScaffold
import com.metoly.metochat.feature.auth.impl.ui.component.ObserveAsEvents
import com.metoly.metochat.feature.auth.impl.ui.component.OnTextEdited
import com.metoly.metochat.feature.auth.impl.ui.component.OrDivider
import com.metoly.metochat.feature.auth.impl.ui.component.SocialSignInButtons
import com.metoly.metochat.feature.auth.impl.ui.component.message
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** Stateful entry point: wires the ViewModel, one-off effects and navigation callbacks. */
@Composable
internal fun SignInDestination(
    onNavigateToSignUp: () -> Unit,
    onNavigateToForgotPassword: () -> Unit,
    onNavigateToVerifyEmail: (email: String) -> Unit,
    viewModel: SignInViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is SignInEffect.NavigateToVerifyEmail -> onNavigateToVerifyEmail(effect.email)
        }
    }
    SignInScreen(
        state = state,
        onAction = viewModel::onAction,
        onNavigateToSignUp = onNavigateToSignUp,
        onNavigateToForgotPassword = onNavigateToForgotPassword,
    )
}

@Composable
internal fun SignInScreen(
    state: SignInUiState,
    onAction: (SignInAction) -> Unit,
    onNavigateToSignUp: () -> Unit,
    onNavigateToForgotPassword: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val emailState = rememberTextFieldState()
    // Passwords are intentionally not saveable: they must not end up in the saved-state bundle.
    val passwordState = remember { TextFieldState() }
    val focusManager = LocalFocusManager.current
    val submit = {
        focusManager.clearFocus()
        onAction(SignInAction.Submit(emailState.text.toString(), passwordState.text.toString()))
    }

    OnTextEdited(emailState) { onAction(SignInAction.EmailEdited) }
    OnTextEdited(passwordState) { onAction(SignInAction.PasswordEdited) }

    AuthScaffold(modifier = modifier) {
        AuthHeader(
            title = stringResource(Res.string.auth_sign_in_title),
            subtitle = stringResource(Res.string.auth_sign_in_subtitle),
            showBrand = true,
        )

        state.error?.let { error ->
            MetoErrorBanner(message = error.message(), onDismiss = { onAction(SignInAction.ErrorDismissed) })
        }

        SocialSignInButtons(
            inProgress = state.socialInProgress,
            enabled = !state.isBusy,
            onClick = { provider -> onAction(SignInAction.SocialSignInClicked(provider)) },
        )

        OrDivider()

        Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
            MetoTextField(
                state = emailState,
                label = stringResource(Res.string.auth_field_email),
                enabled = !state.isBusy,
                errorText = state.emailError?.message(),
                leadingIcon = MetoIcons.Mail,
                contentType = ContentType.EmailAddress + ContentType.Username,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            MetoPasswordField(
                state = passwordState,
                label = stringResource(Res.string.auth_field_password),
                enabled = !state.isBusy,
                errorText = state.passwordError?.message(),
                imeAction = ImeAction.Done,
                onKeyboardAction = { submit() },
            )
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                TextButton(onClick = onNavigateToForgotPassword, enabled = !state.isBusy) {
                    Text(stringResource(Res.string.auth_action_forgot_password))
                }
            }
        }

        MetoPrimaryButton(
            text = stringResource(Res.string.auth_action_sign_in),
            onClick = submit,
            loading = state.isSubmitting,
            enabled = !state.isBusy,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.auth_prompt_no_account),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onNavigateToSignUp, enabled = !state.isBusy) {
                Text(stringResource(Res.string.auth_action_go_to_sign_up))
            }
        }
    }
}
