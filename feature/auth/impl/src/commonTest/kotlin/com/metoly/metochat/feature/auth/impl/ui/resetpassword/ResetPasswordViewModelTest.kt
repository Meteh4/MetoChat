@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.resetpassword

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.CancelPasswordRecoveryUseCase
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.ResetPasswordUseCase
import com.metoly.metochat.core.domain.auth.usecase.SendPasswordResetCodeUseCase
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.feature.auth.impl.fake.FakeAuthRepositories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ResetPasswordViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repositories: FakeAuthRepositories

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repositories = FakeAuthRepositories()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createViewModel() = ResetPasswordViewModel(
        email = "user@example.com",
        observeAuthState = ObserveAuthStateUseCase(repositories),
        resetPassword = ResetPasswordUseCase(repositories),
        sendPasswordResetCode = SendPasswordResetCodeUseCase(repositories),
        cancelPasswordRecovery = CancelPasswordRecoveryUseCase(repositories),
        applicationScope = backgroundScope,
    )

    @Test
    fun validCodeAndPasswordCompleteRecovery() = runTest(dispatcher) {
        val viewModel = createViewModel()

        viewModel.onAction(ResetPasswordAction.Submit("123456", "n3wPassword", "n3wPassword"))
        advanceUntilIdle()

        assertEquals(listOf("user@example.com" to "123456"), repositories.verifyRecoveryCalls)
        assertEquals(listOf("n3wPassword"), repositories.updatePasswordCalls)
        assertIs<AuthState.SignedIn>(repositories.authStateFlow.value)
    }

    @Test
    fun failedPasswordUpdateOnlyRetriesTheUpdate() = runTest(dispatcher) {
        repositories.updatePasswordResult = AppResult.Failure(AuthError.SamePassword)
        val viewModel = createViewModel()

        viewModel.onAction(ResetPasswordAction.Submit("123456", "0ldPassword", "0ldPassword"))
        advanceUntilIdle()
        assertEquals(AuthError.SamePassword, viewModel.state.value.error)
        assertTrue(viewModel.state.value.codeVerified)

        repositories.updatePasswordResult = AppResult.Success(Unit)
        viewModel.onAction(ResetPasswordAction.Submit("", "n3wPassword", "n3wPassword"))
        advanceUntilIdle()

        assertEquals(1, repositories.verifyRecoveryCalls.size)
        assertEquals(listOf("0ldPassword", "n3wPassword"), repositories.updatePasswordCalls)
    }

    @Test
    fun mismatchingConfirmationIsRejectedLocally() = runTest(dispatcher) {
        val viewModel = createViewModel()

        viewModel.onAction(ResetPasswordAction.Submit("123456", "n3wPassword", "different1"))
        advanceUntilIdle()

        assertTrue(repositories.verifyRecoveryCalls.isEmpty())
    }
}
