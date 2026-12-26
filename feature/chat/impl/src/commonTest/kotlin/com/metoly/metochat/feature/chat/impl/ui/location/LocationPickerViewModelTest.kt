@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.location.repository.LocationRepository
import com.metoly.metochat.core.domain.location.usecase.DescribeLocationUseCase
import com.metoly.metochat.core.domain.location.usecase.GetCurrentLocationUseCase
import com.metoly.metochat.core.domain.location.usecase.SearchPlacesUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.Place
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class LocationPickerViewModelTest {

    private class FakeLocationRepository : LocationRepository {
        override var canLocateDevice: Boolean = true
        var currentLocationResult: AppResult<GeoPoint, LocationError> = AppResult.Success(GeoPoint(41.0, 36.0))
        var describeResult: AppResult<Place?, LocationError> = AppResult.Success(null)
        var searchResult: AppResult<List<Place>, LocationError> = AppResult.Success(emptyList())
        val described = mutableListOf<GeoPoint>()
        val searched = mutableListOf<String>()

        override suspend fun currentLocation(): AppResult<GeoPoint, LocationError> = currentLocationResult

        override suspend fun describe(point: GeoPoint): AppResult<Place?, LocationError> {
            described += point
            return describeResult
        }

        override suspend fun search(query: String): AppResult<List<Place>, LocationError> {
            searched += query
            return searchResult
        }
    }

    private val dispatcher = StandardTestDispatcher()
    private val conversationId = ConversationId("conversation")
    private val location = FakeLocationRepository()
    private val messages = FakeMessageRepository()

    private val samsun = GeoPoint(41.2867, 36.33)
    private val port = Place(point = GeoPoint(41.29, 36.34), name = "Samsun Port", address = "Samsun Port, Samsun, Türkiye")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createViewModel(): Pair<LocationPickerViewModel, List<LocationPickerEffect>> {
        val viewModel = LocationPickerViewModel(
            conversationId = conversationId,
            describeLocation = DescribeLocationUseCase(location),
            searchPlaces = SearchPlacesUseCase(location),
            getCurrentLocation = GetCurrentLocationUseCase(location),
            sendMessage = SendMessageUseCase(messages),
        )
        val effects = mutableListOf<LocationPickerEffect>()
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        runCurrent()
        return viewModel to effects
    }

    @Test
    fun addressIsLookedUpOnlyOnceTheMapRests() = runTest(dispatcher) {
        location.describeResult = AppResult.Success(port)
        val (viewModel, _) = createViewModel()

        viewModel.onAction(LocationPickerAction.CenterChanged(GeoPoint(1.0, 1.0)))
        advanceTimeBy(500.milliseconds)
        viewModel.onAction(LocationPickerAction.CenterChanged(samsun))
        assertTrue(viewModel.state.value.isResolving)
        advanceTimeBy(1_001.milliseconds)
        runCurrent()

        assertEquals(listOf(samsun), location.described)
        assertEquals(port, viewModel.state.value.place)
        assertFalse(viewModel.state.value.isResolving)
    }

    @Test
    fun pickedSearchResultKeepsItsNameWhenTheCameraArrives() = runTest(dispatcher) {
        location.searchResult = AppResult.Success(listOf(port))
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(LocationPickerAction.Search("samsun port"))
        runCurrent()
        assertEquals(listOf(port), viewModel.state.value.results)

        viewModel.onAction(LocationPickerAction.SelectPlace(port))
        viewModel.onAction(LocationPickerAction.CenterChanged(port.point))
        advanceTimeBy(2_000.milliseconds)
        runCurrent()

        assertTrue(location.described.isEmpty())
        assertEquals(port, viewModel.state.value.place)
        assertTrue(viewModel.state.value.results.isEmpty())
        assertEquals(listOf<LocationPickerEffect>(LocationPickerEffect.MoveCamera(port.point)), effects)
    }

    @Test
    fun blankSearchDoesNothing() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()

        viewModel.onAction(LocationPickerAction.Search("   "))
        runCurrent()

        assertTrue(location.searched.isEmpty())
        assertFalse(viewModel.state.value.hasSearched)
    }

    @Test
    fun failedSearchIsReported() = runTest(dispatcher) {
        location.searchResult = AppResult.Failure(LocationError.Network)
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(LocationPickerAction.Search("samsun"))
        runCurrent()

        assertFalse(viewModel.state.value.isSearching)
        assertEquals(listOf<LocationPickerEffect>(LocationPickerEffect.ShowLocationError(LocationError.Network)), effects)
    }

    @Test
    fun locatingMovesTheCameraToTheDevice() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(LocationPickerAction.LocateDevice)
        assertTrue(viewModel.state.value.isLocating)
        runCurrent()

        assertFalse(viewModel.state.value.isLocating)
        assertEquals(GeoPoint(41.0, 36.0), viewModel.state.value.deviceLocation)
        assertEquals(listOf<LocationPickerEffect>(LocationPickerEffect.MoveCamera(GeoPoint(41.0, 36.0), fly = true)), effects)
    }

    @Test
    fun pinOnTheDeviceIsYourLocationAndAStreetAwayIsNot() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        viewModel.onAction(LocationPickerAction.LocateDevice)
        runCurrent()

        viewModel.onAction(LocationPickerAction.CenterChanged(GeoPoint(41.0001, 36.0001)))
        assertTrue(viewModel.state.value.isAtDeviceLocation)

        viewModel.onAction(LocationPickerAction.CenterChanged(GeoPoint(41.002, 36.0)))
        assertFalse(viewModel.state.value.isAtDeviceLocation)
    }

    @Test
    fun aFailedLocateLeavesTheDeviceUnknown() = runTest(dispatcher) {
        location.currentLocationResult = AppResult.Failure(LocationError.Disabled)
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(LocationPickerAction.LocateDevice)
        runCurrent()

        assertNull(viewModel.state.value.deviceLocation)
        assertEquals(listOf<LocationPickerEffect>(LocationPickerEffect.ShowLocationError(LocationError.Disabled)), effects)
    }

    @Test
    fun deviceWithoutLocationHidesTheButton() = runTest(dispatcher) {
        location.canLocateDevice = false

        val (viewModel, _) = createViewModel()

        assertFalse(viewModel.state.value.canLocateDevice)
    }

    @Test
    fun sendingUsesThePlaceUnderThePin() = runTest(dispatcher) {
        location.describeResult = AppResult.Success(port)
        val (viewModel, effects) = createViewModel()
        viewModel.onAction(LocationPickerAction.CenterChanged(samsun))
        advanceTimeBy(1_001.milliseconds)
        runCurrent()

        viewModel.onAction(LocationPickerAction.Send(samsun))
        runCurrent()

        assertEquals(listOf<MessageDraft>(MessageDraft.Location(samsun, "Samsun Port, Samsun, Türkiye")), messages.sent)
        assertEquals(listOf<LocationPickerEffect>(LocationPickerEffect.Sent), effects)
    }

    @Test
    fun aSecondTapWhileClosingDoesNotSendAgain() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(LocationPickerAction.Send(samsun))
        viewModel.onAction(LocationPickerAction.Send(samsun))
        runCurrent()

        assertEquals(1, messages.sent.size)
        assertEquals(listOf<LocationPickerEffect>(LocationPickerEffect.Sent), effects)
    }

    @Test
    fun locationWithoutANameIsSentAsCoordinates() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        viewModel.onAction(LocationPickerAction.CenterChanged(samsun))
        advanceTimeBy(1_001.milliseconds)
        runCurrent()
        assertNull(viewModel.state.value.place)

        viewModel.onAction(LocationPickerAction.Send(samsun))
        runCurrent()

        assertEquals(listOf<MessageDraft>(MessageDraft.Location(samsun, label = null)), messages.sent)
    }

    @Test
    fun deniedPermissionIsReported() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(LocationPickerAction.LocationPermissionDenied)
        runCurrent()

        assertEquals(listOf<LocationPickerEffect>(LocationPickerEffect.ShowLocationError(LocationError.PermissionDenied)), effects)
    }
}
