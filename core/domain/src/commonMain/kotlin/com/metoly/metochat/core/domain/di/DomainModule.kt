package com.metoly.metochat.core.domain.di

import com.metoly.metochat.core.domain.auth.usecase.CancelPasswordRecoveryUseCase
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.ObserveExternalAuthErrorsUseCase
import com.metoly.metochat.core.domain.auth.usecase.ResendSignUpCodeUseCase
import com.metoly.metochat.core.domain.auth.usecase.ResetPasswordUseCase
import com.metoly.metochat.core.domain.auth.usecase.SendPasswordResetCodeUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithEmailUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithProviderUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignUpWithEmailUseCase
import com.metoly.metochat.core.domain.auth.usecase.VerifySignUpCodeUseCase
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.module

public val domainModule: Module = module {
    factoryOf(::ObserveAuthStateUseCase)
    factoryOf(::SignOutUseCase)
    factoryOf(::SignInWithEmailUseCase)
    factoryOf(::SignUpWithEmailUseCase)
    factoryOf(::VerifySignUpCodeUseCase)
    factoryOf(::ResendSignUpCodeUseCase)
    factoryOf(::SignInWithProviderUseCase)
    factoryOf(::ObserveExternalAuthErrorsUseCase)
    factoryOf(::SendPasswordResetCodeUseCase)
    factoryOf(::ResetPasswordUseCase)
    factoryOf(::CancelPasswordRecoveryUseCase)
}
