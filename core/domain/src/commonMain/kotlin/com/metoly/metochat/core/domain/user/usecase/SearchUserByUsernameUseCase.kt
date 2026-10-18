@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.domain.validation.UsernameValidator
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserProfile

/**
 * Finds the user who owns [username] so a friend request can be sent to them.
 * Fails with [FriendError.UserNotFound] for unknown or malformed usernames and with
 * [FriendError.CannotAddYourself] when the signed-in user searches for themselves.
 */
public class SearchUserByUsernameUseCase(
    private val userRepository: UserRepository,
    private val sessionRepository: SessionRepository,
) {
    public suspend operator fun invoke(username: String): AppResult<UserProfile, FriendError> {
        if (UsernameValidator.validate(username) != null) return AppResult.Failure(FriendError.UserNotFound)

        return when (val result = userRepository.findByUsername(UsernameValidator.normalize(username))) {
            is AppResult.Failure -> result
            is AppResult.Success -> {
                val profile = result.data
                val myId = (sessionRepository.authState.value as? AuthState.SignedIn)?.user?.id
                when {
                    profile == null -> AppResult.Failure(FriendError.UserNotFound)
                    profile.id.value == myId -> AppResult.Failure(FriendError.CannotAddYourself)
                    else -> AppResult.Success(profile)
                }
            }
        }
    }
}
