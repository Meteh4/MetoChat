@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.fake.FakeProfileRepository
import com.metoly.metochat.core.domain.fake.FakeSessionRepository
import com.metoly.metochat.core.domain.user.usecase.DeleteAccountUseCase
import com.metoly.metochat.core.domain.user.usecase.SendAccountDeletionCodeUseCase
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.validation.CodeValidationError
import com.metoly.metochat.core.model.validation.EmailValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class AccountDeletionUseCasesTest {

    @Test
    fun `sendAccountDeletionCode delegates to session repository and maps errors`() = runTest {
        val session = FakeSessionRepository(signedInUserId = "me")
        val useCase = SendAccountDeletionCodeUseCase(session)

        assertEquals(AppResult.Success(Unit), useCase())
        assertEquals(1, session.sendReauthenticationCodeCalls)

        session.reauthenticationResult = AppResult.Failure(AuthError.EmailSendLimitReached)
        assertEquals(AppResult.Failure(AccountDeletionError.EmailSendLimitReached), useCase())

        session.reauthenticationResult = AppResult.Failure(AuthError.EmailDeliveryFailed)
        assertEquals(AppResult.Failure(AccountDeletionError.EmailDeliveryFailed), useCase())

        session.reauthenticationResult = AppResult.Failure(AuthError.Network)
        assertEquals(AppResult.Failure(AccountDeletionError.Network), useCase())
    }

    @Test
    fun `deleteAccount rejects blank or malformed email before hitting the server`() = runTest {
        val profile = FakeProfileRepository()
        val session = FakeSessionRepository(signedInUserId = "me")
        val useCase = DeleteAccountUseCase(profile, session)

        assertEquals(
            AppResult.Failure(AccountDeletionError.InvalidEmail(EmailValidationError.Blank)),
            useCase(email = "   ", currentAccountEmail = "me@example.com", code = "12345678"),
        )
        assertEquals(
            AppResult.Failure(AccountDeletionError.InvalidEmail(EmailValidationError.InvalidFormat)),
            useCase(email = "not-an-email", currentAccountEmail = "me@example.com", code = "12345678"),
        )
        assertTrue(profile.deletedAccounts.isEmpty())
        assertEquals(0, session.signOutCalls)
    }

    @Test
    fun `deleteAccount rejects email that does not match the signed-in account`() = runTest {
        val profile = FakeProfileRepository()
        val session = FakeSessionRepository(signedInUserId = "me")
        val useCase = DeleteAccountUseCase(profile, session)

        assertEquals(
            AppResult.Failure(AccountDeletionError.EmailMismatch),
            useCase(email = "other@example.com", currentAccountEmail = "me@example.com", code = "12345678"),
        )
        assertEquals(
            AppResult.Failure(AccountDeletionError.EmailMismatch),
            useCase(email = "me@example.com", currentAccountEmail = null, code = "12345678"),
        )
        assertTrue(profile.deletedAccounts.isEmpty())
        assertEquals(0, session.signOutCalls)
    }

    @Test
    fun `deleteAccount rejects blank or invalid OTP code before hitting the server`() = runTest {
        val profile = FakeProfileRepository()
        val session = FakeSessionRepository(signedInUserId = "me")
        val useCase = DeleteAccountUseCase(profile, session)

        assertEquals(
            AppResult.Failure(AccountDeletionError.InvalidCode(CodeValidationError.Blank)),
            useCase(email = "me@example.com", currentAccountEmail = "me@example.com", code = "   "),
        )
        assertEquals(
            AppResult.Failure(AccountDeletionError.InvalidCode(CodeValidationError.Invalid)),
            useCase(email = "me@example.com", currentAccountEmail = "me@example.com", code = "12ab56"),
        )
        assertTrue(profile.deletedAccounts.isEmpty())
        assertEquals(0, session.signOutCalls)
    }

    @Test
    fun `deleteAccount normalizes email and code, calls repository, and signs out on success`() = runTest {
        val profile = FakeProfileRepository()
        val session = FakeSessionRepository(signedInUserId = "me")
        val useCase = DeleteAccountUseCase(profile, session)

        val result = useCase(
            email = "  ME@Example.com ",
            currentAccountEmail = "me@example.com",
            code = " 1234 5678 ",
        )

        assertEquals(AppResult.Success(Unit), result)
        assertEquals(listOf("ME@Example.com" to "12345678"), profile.deletedAccounts)
        assertEquals(1, session.signOutCalls)
    }

    @Test
    fun `deleteAccount does not sign out when server rejects the code`() = runTest {
        val profile = FakeProfileRepository(
            deleteAccountResult = AppResult.Failure(AccountDeletionError.InvalidOrExpiredCode),
        )
        val session = FakeSessionRepository(signedInUserId = "me")
        val useCase = DeleteAccountUseCase(profile, session)

        val result = useCase(
            email = "me@example.com",
            currentAccountEmail = "me@example.com",
            code = "12345678",
        )

        assertEquals(AppResult.Failure(AccountDeletionError.InvalidOrExpiredCode), result)
        assertEquals(listOf("me@example.com" to "12345678"), profile.deletedAccounts)
        assertEquals(0, session.signOutCalls)
    }
}
