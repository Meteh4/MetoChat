@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.auth.impl.navigation.AuthEntryProviderInstaller
import com.metoly.metochat.feature.auth.impl.ui.forgotpassword.ForgotPasswordViewModel
import com.metoly.metochat.feature.auth.impl.ui.resetpassword.ResetPasswordViewModel
import com.metoly.metochat.feature.auth.impl.ui.signin.SignInViewModel
import com.metoly.metochat.feature.auth.impl.ui.signup.SignUpViewModel
import com.metoly.metochat.feature.auth.impl.ui.verifyemail.VerifyEmailViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

val authFeatureModule: Module = module {
    viewModelOf(::SignInViewModel)
    viewModelOf(::SignUpViewModel)
    viewModelOf(::ForgotPasswordViewModel)
    viewModel { (email: String, codeJustSent: Boolean) ->
        VerifyEmailViewModel(
            email = email,
            codeJustSent = codeJustSent,
            verifySignUpCode = get(),
            resendSignUpCode = get(),
        )
    }
    viewModel { (email: String) ->
        ResetPasswordViewModel(
            email = email,
            observeAuthState = get(),
            resetPassword = get(),
            sendPasswordResetCode = get(),
            cancelPasswordRecovery = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
    single<EntryProviderInstaller>(named("auth")) { AuthEntryProviderInstaller() }
}
