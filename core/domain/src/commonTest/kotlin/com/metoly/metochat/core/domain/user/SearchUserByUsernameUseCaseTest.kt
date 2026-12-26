@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.fake.FakeSessionRepository
import com.metoly.metochat.core.domain.fake.FakeUserRepository
import com.metoly.metochat.core.domain.user.usecase.SearchUserByUsernameUseCase
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchUserByUsernameUseCaseTest {

    private val jane = UserProfile(id = UserId("jane-id"), username = "jane", displayName = "Jane Doe")

    @Test
    fun malformedUsernameFailsWithoutHittingTheRepository() = runTest {
        val users = FakeUserRepository()
        val useCase = SearchUserByUsernameUseCase(users, FakeSessionRepository(signedInUserId = "me"))

        assertEquals(AppResult.Failure(FriendError.UserNotFound), useCase("no spaces allowed"))
        assertTrue(users.searchedUsernames.isEmpty())
    }

    @Test
    fun usernameIsNormalizedBeforeSearching() = runTest {
        val users = FakeUserRepository(AppResult.Success(jane))
        val useCase = SearchUserByUsernameUseCase(users, FakeSessionRepository(signedInUserId = "me"))

        assertEquals(AppResult.Success(jane), useCase("  @Jane "))
        assertEquals(listOf("jane"), users.searchedUsernames)
    }

    @Test
    fun unknownUsernameFailsWithUserNotFound() = runTest {
        val useCase = SearchUserByUsernameUseCase(FakeUserRepository(), FakeSessionRepository(signedInUserId = "me"))

        assertEquals(AppResult.Failure(FriendError.UserNotFound), useCase("ghost"))
    }

    @Test
    fun searchingForYourselfFails() = runTest {
        val useCase = SearchUserByUsernameUseCase(
            FakeUserRepository(AppResult.Success(jane)),
            FakeSessionRepository(signedInUserId = "jane-id"),
        )

        assertEquals(AppResult.Failure(FriendError.CannotAddYourself), useCase("jane"))
    }

    @Test
    fun repositoryFailuresArePassedThrough() = runTest {
        val useCase = SearchUserByUsernameUseCase(
            FakeUserRepository(AppResult.Failure(FriendError.Network)),
            FakeSessionRepository(signedInUserId = "me"),
        )

        assertEquals(AppResult.Failure(FriendError.Network), useCase("jane"))
    }
}
