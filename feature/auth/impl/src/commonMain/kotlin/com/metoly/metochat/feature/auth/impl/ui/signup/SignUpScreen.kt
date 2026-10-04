package com.metoly.metochat.feature.auth.impl.ui.signup

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoPasswordField
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.PasswordPolicy
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_go_to_sign_in
import com.metoly.metochat.feature.auth.impl.resources.auth_action_sign_up
import com.metoly.metochat.feature.auth.impl.resources.auth_display_name_hint
import com.metoly.metochat.feature.auth.impl.resources.auth_field_confirm_password
import com.metoly.metochat.feature.auth.impl.resources.auth_field_display_name
import com.metoly.metochat.feature.auth.impl.resources.auth_field_email
import com.metoly.metochat.feature.auth.impl.resources.auth_field_password
import com.metoly.metochat.feature.auth.impl.resources.auth_prompt_have_account
import com.metoly.metochat.feature.auth.impl.resources.auth_sign_up_subtitle
import com.metoly.metochat.feature.auth.impl.resources.auth_sign_up_title
import com.metoly.metochat.feature.auth.impl.ui.component.AuthHeader
import com.metoly.metochat.feature.auth.impl.ui.component.AuthScaffold
import com.metoly.metochat.feature.auth.impl.ui.component.ObserveAsEvents
import com.metoly.metochat.feature.auth.impl.ui.component.OnTextEdited
import com.metoly.metochat.feature.auth.impl.ui.component.OrDivider
import com.metoly.metochat.feature.auth.impl.ui.component.PasswordRequirements
import com.metoly.metochat.feature.auth.impl.ui.component.SocialSignInButtons
import com.metoly.metochat.feature.auth.impl.ui.component.message
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun SignUpDestination(
    onNavigateBack: () -> Unit,
    onNavigateToVerifyEmail: (email: String) -> Unit,
    viewModel: SignUpViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is SignUpEffect.NavigateToVerifyEmail -> onNavigateToVerifyEmail(effect.email)
        }
    }
    SignUpScreen(state = state, onAction = viewModel::onAction, onNavigateBack = onNavigateBack)
}

@Composable
internal fun SignUpScreen(
    state: SignUpUiState,
    onAction: (SignUpAction) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayNameState = rememberTextFieldState()
    val emailState = rememberTextFieldState()
    val passwordState = remember { TextFieldState() }
    val confirmPasswordState = remember { TextFieldState() }
    val passwordChecks by remember {
        derivedStateOf { PasswordPolicy.check(passwordState.text.toString()) }
    }
    val focusManager = LocalFocusManager.current
    val submit = {
        focusManager.clearFocus()
        onAction(
            SignUpAction.Submit(
                displayName = displayNameState.text.toString(),
                email = emailState.text.toString(),
                password = passwordState.text.toString(),
                confirmPassword = confirmPasswordState.text.toString(),
            ),
        )
    }

    OnTextEdited(displayNameState) { onAction(SignUpAction.DisplayNameEdited) }
    OnTextEdited(emailState) { onAction(SignUpAction.EmailEdited) }
    OnTextEdited(passwordState) { onAction(SignUpAction.PasswordEdited) }
    OnTextEdited(confirmPasswordState) { onAction(SignUpAction.ConfirmPasswordEdited) }

    AuthScaffold(modifier = modifier, onBack = onNavigateBack) {
        AuthHeader(
            title = stringResource(Res.string.auth_sign_up_title),
            subtitle = stringResource(Res.string.auth_sign_up_subtitle),
        )

        state.error?.let { error ->
            MetoErrorBanner(message = error.message(), onDismiss = { onAction(SignUpAction.ErrorDismissed) })
        }

        SocialSignInButtons(
            inProgress = state.socialInProgress,
            enabled = !state.isBusy,
            onClick = { provider -> onAction(SignUpAction.SocialSignInClicked(provider)) },
        )

        OrDivider()

        Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
            MetoTextField(
                state = displayNameState,
                label = stringResource(Res.string.auth_field_display_name),
                enabled = !state.isBusy,
                errorText = state.displayNameError?.message(),
                supportingText = stringResource(Res.string.auth_display_name_hint),
                leadingIcon = MetoIcons.Person,
                contentType = ContentType.PersonFullName,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            MetoTextField(
                state = emailState,
                label = stringResource(Res.string.auth_field_email),
                enabled = !state.isBusy,
                errorText = state.emailError?.message(),
                leadingIcon = MetoIcons.Mail,
                contentType = ContentType.EmailAddress + ContentType.NewUsername,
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
                isNewPassword = true,
                imeAction = ImeAction.Next,
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            PasswordRequirements(checks = passwordChecks)
            MetoPasswordField(
                state = confirmPasswordState,
                label = stringResource(Res.string.auth_field_confirm_password),
                enabled = !state.isBusy,
                errorText = state.confirmPasswordError?.message(),
                isNewPassword = true,
                imeAction = ImeAction.Done,
                onKeyboardAction = { submit() },
            )
        }

        MetoPrimaryButton(
            text = stringResource(Res.string.auth_action_sign_up),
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
                text = stringResource(Res.string.auth_prompt_have_account),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onNavigateBack, enabled = !state.isBusy) {
                Text(stringResource(Res.string.auth_action_go_to_sign_in))
            }
        }
    }
}
