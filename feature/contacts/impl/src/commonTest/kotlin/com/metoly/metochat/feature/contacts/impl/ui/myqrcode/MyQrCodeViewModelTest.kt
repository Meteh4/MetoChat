@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.feature.contacts.impl.fake.FakeUserRepository
import com.metoly.metochat.feature.contacts.impl.fake.profile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class MyQrCodeViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun profileBecomesCanonicalLinkAndQrMatrix() = runTest(dispatcher) {
        val me = profile("me", username = "metoly")
        val viewModel = MyQrCodeViewModel(
            ObserveCurrentUserProfileUseCase(FakeUserRepository(currentProfile = me)),
        )
        backgroundScope.launch { viewModel.state.collect {} }

        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertEquals("@metoly", state.handle)
        assertEquals("metochat://user/metoly", state.link)
        assertEquals(29, state.qr?.size)
        assertTrue(state.qr?.darkModules?.isNotEmpty() == true)
    }

    @Test
    fun missingProfileMovesFromColdStartLoadingToUnavailable() = runTest(dispatcher) {
        val viewModel = MyQrCodeViewModel(
            ObserveCurrentUserProfileUseCase(FakeUserRepository()),
        )
        assertTrue(viewModel.state.value.isLoading)
        backgroundScope.launch { viewModel.state.collect {} }

        advanceUntilIdle()

        assertFalse(viewModel.state.value.isLoading)
        assertNull(viewModel.state.value.link)
        assertNull(viewModel.state.value.qr)
    }

    @Test
    fun invalidStoredUsernameShowsUnavailableState() = runTest(dispatcher) {
        val invalid = profile("me", username = "bad handle")
        val viewModel = MyQrCodeViewModel(
            ObserveCurrentUserProfileUseCase(FakeUserRepository(currentProfile = invalid)),
        )
        backgroundScope.launch { viewModel.state.collect {} }

        advanceUntilIdle()

        assertFalse(viewModel.state.value.isLoading)
        assertNull(viewModel.state.value.link)
    }

    @Test
    fun copyAndShareEmitTheExactSameCanonicalLink() = runTest(dispatcher) {
        val me = profile("me", username = "metoly")
        val viewModel = MyQrCodeViewModel(
            ObserveCurrentUserProfileUseCase(FakeUserRepository(currentProfile = me)),
        )
        val effects = mutableListOf<MyQrCodeEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(MyQrCodeAction.CopyLinkClicked)
        viewModel.onAction(MyQrCodeAction.ShareLinkClicked)
        advanceUntilIdle()

        assertEquals(
            listOf(
                MyQrCodeEffect.CopyLink("metochat://user/metoly"),
                MyQrCodeEffect.ShareLink("metochat://user/metoly"),
            ),
            effects,
        )
    }
}
