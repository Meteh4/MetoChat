package com.metoly.metochat.core.domain.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

class FakeSessionRepository(signedInUserId: String?) : SessionRepository {

    override val authState: StateFlow<AuthState> = MutableStateFlow(
        if (signedInUserId == null) AuthState.SignedOut else AuthState.SignedIn(AuthUser(id = signedInUserId)),
    )

    override suspend fun signOut(): EmptyResult<AuthError> = AppResult.Success(Unit)
}

class FakeUserRepository(
    private val findResult: AppResult<UserProfile?, FriendError> = AppResult.Success(null),
) : UserRepository {

    val searchedUsernames: MutableList<String> = mutableListOf()

    override fun observeCurrentUserProfile(): Flow<UserProfile?> = flowOf(null)

    override suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError> {
        searchedUsernames += username
        return findResult
    }
}
