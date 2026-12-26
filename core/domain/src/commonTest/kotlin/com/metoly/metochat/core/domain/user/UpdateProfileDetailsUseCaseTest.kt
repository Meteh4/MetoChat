@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.fake.FakeProfileRepository
import com.metoly.metochat.core.domain.user.usecase.UpdateProfileDetailsUseCase
import com.metoly.metochat.core.model.user.ProfileDetails
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.validation.DisplayNameValidationError
import com.metoly.metochat.core.model.validation.UsernameValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class UpdateProfileDetailsUseCaseTest {

    @Test
    fun `normalizes the fields before saving them`() = runTest {
        val repository = FakeProfileRepository()
        val useCase = UpdateProfileDetailsUseCase(repository)

        val result = useCase(firstName = "  Ada   ", lastName = " Lovelace  King ", username = " @Ada_Lovelace ")

        assertEquals(AppResult.Success(Unit), result)
        assertEquals(
            listOf(ProfileDetails(firstName = "Ada", lastName = "Lovelace King", username = "ada_lovelace")),
            repository.savedDetails,
        )
    }

    @Test
    fun `an empty last name is stored as none`() = runTest {
        val repository = FakeProfileRepository()

        UpdateProfileDetailsUseCase(repository)(firstName = "Ada", lastName = "   ", username = "ada")

        assertEquals(listOf(ProfileDetails(firstName = "Ada", lastName = null, username = "ada")), repository.savedDetails)
        assertEquals("Ada", repository.savedDetails.single().displayName)
    }

    @Test
    fun `the first invalid field is reported without saving`() = runTest {
        val repository = FakeProfileRepository()
        val useCase = UpdateProfileDetailsUseCase(repository)

        assertEquals(
            AppResult.Failure(ProfileError.InvalidFirstName(DisplayNameValidationError.Blank)),
            useCase(firstName = " ", lastName = "", username = "ada"),
        )
        assertEquals(
            AppResult.Failure(ProfileError.InvalidFirstName(DisplayNameValidationError.TooShort)),
            useCase(firstName = "A", lastName = "", username = "ada"),
        )
        assertEquals(
            AppResult.Failure(ProfileError.InvalidLastName(DisplayNameValidationError.TooLong)),
            useCase(firstName = "Ada", lastName = "x".repeat(33), username = "ada"),
        )
        assertEquals(
            AppResult.Failure(ProfileError.InvalidUsername(UsernameValidationError.Invalid)),
            useCase(firstName = "Ada", lastName = "", username = "ada lovelace"),
        )
        assertTrue(repository.savedDetails.isEmpty())
    }

    @Test
    fun `a taken username is passed through from the repository`() = runTest {
        val repository = FakeProfileRepository(detailsResult = AppResult.Failure(ProfileError.UsernameTaken))

        val result = UpdateProfileDetailsUseCase(repository)(firstName = "Ada", lastName = "", username = "ada")

        assertEquals(AppResult.Failure(ProfileError.UsernameTaken), result)
    }
}
