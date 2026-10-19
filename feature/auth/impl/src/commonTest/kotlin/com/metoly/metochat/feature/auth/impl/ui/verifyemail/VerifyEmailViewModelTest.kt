@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.verifyemail

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.ResendSignUpCodeUseCase
import com.metoly.metochat.core.domain.auth.usecase.VerifySignUpCodeUseCase
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.feature.auth.impl.fake.FakeAuthRepositories
import com.metoly.metochat.feature.auth.impl.ui.common.RESEND_COOLDOWN_SECONDS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class VerifyEmailViewModelTest {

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

    private fun createViewModel(codeJustSent: Boolean) = VerifyEmailViewModel(
        email = "user@example.com",
        codeJustSent = codeJustSent,
        verifySignUpCode = VerifySignUpCodeUseCase(repositories),
        resendSignUpCode = ResendSignUpCodeUseCase(repositories),
    )

    @Test
    fun afterSignUpTheResendButtonCoolsDown() = runTest(dispatcher) {
        val viewModel = createViewModel(codeJustSent = true)
        runCurrent()

        assertEquals(RESEND_COOLDOWN_SECONDS, viewModel.state.value.resendCooldownSeconds)
    }

    @Test
    fun fromSignInTheUserCanRequestACodeImmediately() = runTest(dispatcher) {
        val viewModel = createViewModel(codeJustSent = false)
        runCurrent()
        assertEquals(0, viewModel.state.value.resendCooldownSeconds)

        viewModel.onAction(VerifyEmailAction.ResendClicked)
        runCurrent()

        assertEquals(listOf("user@example.com"), repositories.resendCalls)
        assertTrue(viewModel.state.value.codeResent)
        assertEquals(RESEND_COOLDOWN_SECONDS, viewModel.state.value.resendCooldownSeconds)
    }

    @Test
    fun emailQuotaErrorIsShownAndStartsTheCooldown() = runTest(dispatcher) {
        repositories.resendResult = AppResult.Failure(AuthError.EmailSendLimitReached)
        val viewModel = createViewModel(codeJustSent = false)
        runCurrent()

        viewModel.onAction(VerifyEmailAction.ResendClicked)
        runCurrent()

        assertEquals(AuthError.EmailSendLimitReached, viewModel.state.value.error)
        assertFalse(viewModel.state.value.codeResent)
        assertEquals(RESEND_COOLDOWN_SECONDS, viewModel.state.value.resendCooldownSeconds)

        advanceTimeBy((RESEND_COOLDOWN_SECONDS * 1_000L + 1).milliseconds)
        assertEquals(0, viewModel.state.value.resendCooldownSeconds)
    }
}
