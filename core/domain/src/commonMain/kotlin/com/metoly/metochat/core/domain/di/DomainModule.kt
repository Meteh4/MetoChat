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
import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveIncomingFriendRequestsUseCase
import com.metoly.metochat.core.domain.friend.usecase.RespondToFriendRequestUseCase
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.domain.user.usecase.SearchUserByUsernameUseCase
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

    factoryOf(::ObserveCurrentUserProfileUseCase)
    factoryOf(::SearchUserByUsernameUseCase)
    factoryOf(::ObserveIncomingFriendRequestsUseCase)
    factoryOf(::ObserveFriendsUseCase)
    factoryOf(::SendFriendRequestUseCase)
    factoryOf(::RespondToFriendRequestUseCase)
    factoryOf(::ObserveConversationsUseCase)
    factoryOf(::CreateDirectConversationUseCase)
    factoryOf(::ObserveOnlineUsersUseCase)
}
