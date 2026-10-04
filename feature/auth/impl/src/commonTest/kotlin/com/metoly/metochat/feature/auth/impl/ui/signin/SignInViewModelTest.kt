package com.metoly.metochat.feature.auth.impl.ui.signin

import app.cash.turbine.test
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.ObserveExternalAuthErrorsUseCase
import com.metoly.metochat.core.domain.auth.usecase.ResendSignUpCodeUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithEmailUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithProviderUseCase
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SocialProvider
import com.metoly.metochat.core.model.validation.EmailValidationError
import com.metoly.metochat.core.model.validation.PasswordValidationError
import com.metoly.metochat.feature.auth.impl.fake.FakeAuthRepositories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SignInViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repositories: FakeAuthRepositories
    private lateinit var viewModel: SignInViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repositories = FakeAuthRepositories()
        viewModel = SignInViewModel(
            signInWithEmail = SignInWithEmailUseCase(repositories),
            signInWithProvider = SignInWithProviderUseCase(repositories),
            resendSignUpCode = ResendSignUpCodeUseCase(repositories),
            observeExternalAuthErrors = ObserveExternalAuthErrorsUseCase(repositories),
        )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun invalidInputShowsFieldErrorsWithoutCallingTheServer() = runTest(dispatcher) {
        viewModel.onAction(SignInAction.Submit(email = "not-an-email", password = ""))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(EmailValidationError.Invalid, state.emailError)
        assertEquals(PasswordValidationError.Blank, state.passwordError)
        assertTrue(repositories.signInCalls.isEmpty())
    }

    @Test
    fun emailIsTrimmedBeforeSignIn() = runTest(dispatcher) {
        viewModel.onAction(SignInAction.Submit(email = "  user@example.com ", password = "secret123"))
        advanceUntilIdle()

        assertEquals(listOf("user@example.com" to "secret123"), repositories.signInCalls)
        assertFalse(viewModel.state.value.isSubmitting)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun serverErrorIsShownAndLoadingStops() = runTest(dispatcher) {
        repositories.signInResult = AppResult.Failure(AuthError.InvalidCredentials)

        viewModel.onAction(SignInAction.Submit(email = "user@example.com", password = "wrong-pass1"))
        advanceUntilIdle()

        assertEquals(AuthError.InvalidCredentials, viewModel.state.value.error)
        assertFalse(viewModel.state.value.isSubmitting)
    }

    @Test
    fun unconfirmedEmailResendsCodeAndNavigatesToVerification() = runTest(dispatcher) {
        repositories.signInResult = AppResult.Failure(AuthError.EmailNotConfirmed)

        viewModel.effects.test {
            viewModel.onAction(SignInAction.Submit(email = "user@example.com", password = "secret123"))
            assertEquals(SignInEffect.NavigateToVerifyEmail("user@example.com"), awaitItem())
        }
        assertEquals(listOf("user@example.com"), repositories.resendCalls)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun editingAFieldClearsItsError() = runTest(dispatcher) {
        viewModel.onAction(SignInAction.Submit(email = "", password = ""))
        advanceUntilIdle()

        viewModel.onAction(SignInAction.EmailEdited)

        assertNull(viewModel.state.value.emailError)
        assertEquals(PasswordValidationError.Blank, viewModel.state.value.passwordError)
    }

    @Test
    fun socialSignInFailureIsShown() = runTest(dispatcher) {
        repositories.socialResult = AppResult.Failure(AuthError.ProviderDisabled)

        viewModel.onAction(SignInAction.SocialSignInClicked(SocialProvider.Apple))
        advanceUntilIdle()

        assertEquals(AuthError.ProviderDisabled, viewModel.state.value.error)
        assertNull(viewModel.state.value.socialInProgress)
    }

    @Test
    fun externalOAuthErrorIsShown() = runTest(dispatcher) {
        advanceUntilIdle() // start collecting

        repositories.externalErrors.emit(AuthError.SignInCancelled)
        advanceUntilIdle()

        assertEquals(AuthError.SignInCancelled, viewModel.state.value.error)
    }
}
