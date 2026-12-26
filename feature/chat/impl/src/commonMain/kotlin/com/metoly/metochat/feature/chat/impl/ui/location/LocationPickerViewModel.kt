@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.location.usecase.DescribeLocationUseCase
import com.metoly.metochat.core.domain.location.usecase.GetCurrentLocationUseCase
import com.metoly.metochat.core.domain.location.usecase.SearchPlacesUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.distanceTo
import com.metoly.metochat.core.model.message.MessageDraft
import kotlin.math.abs
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * Choosing a location to send (MVI). The address under the pin is looked up once the map has
 * rested for a moment (OpenStreetMap's Nominatim allows one request per second, and results are
 * cached); a place picked from the search keeps its name instead of being looked up again.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
internal class LocationPickerViewModel(
    private val conversationId: ConversationId,
    private val describeLocation: DescribeLocationUseCase,
    private val searchPlaces: SearchPlacesUseCase,
    private val getCurrentLocation: GetCurrentLocationUseCase,
    private val sendMessage: SendMessageUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(LocationPickerUiState(canLocateDevice = getCurrentLocation.isSupported))
    val state: StateFlow<LocationPickerUiState> = _state.asStateFlow()

    private val _effects = Channel<LocationPickerEffect>(Channel.BUFFERED)
    val effects: Flow<LocationPickerEffect> = _effects.receiveAsFlow()

    private val center = MutableStateFlow<GeoPoint?>(null)
    private var searchJob: Job? = null
    private var locateJob: Job? = null

    /** The screen closes once a location is sent; a second tap meanwhile must not send it again. */
    private var hasSent = false

    init {
        viewModelScope.launch {
            // `null` (a picked place) also restarts the debounce, dropping a pending lookup.
            center.debounce(DESCRIBE_DEBOUNCE_MILLIS.milliseconds)
                .filterNotNull()
                .collectLatest { point -> describe(point) }
        }
    }

    fun onAction(action: LocationPickerAction) {
        when (action) {
            is LocationPickerAction.CenterChanged -> onCenterChanged(action.center)
            is LocationPickerAction.Search -> search(action.query)
            LocationPickerAction.ClearSearch -> {
                searchJob?.cancel()
                _state.update { it.copy(results = persistentListOf(), isSearching = false, hasSearched = false) }
            }
            is LocationPickerAction.SelectPlace -> {
                center.value = null
                _state.update { it.copy(place = action.place, isResolving = false, results = persistentListOf(), hasSearched = false) }
                emit(LocationPickerEffect.MoveCamera(action.place.point))
            }
            LocationPickerAction.LocateDevice -> locate()
            LocationPickerAction.LocationPermissionDenied ->
                emit(LocationPickerEffect.ShowLocationError(LocationError.PermissionDenied))
            is LocationPickerAction.Send -> send(action.center)
        }
    }

    private fun onCenterChanged(point: GeoPoint) {
        val device = _state.value.deviceLocation
        val isAtDevice = device != null && device.distanceTo(point) <= AT_DEVICE_METRES
        val known = _state.value.place
        // The camera arriving at a picked place: keep its name.
        if (known != null && known.point.isNear(point)) {
            center.value = null
            _state.update { it.copy(isAtDeviceLocation = isAtDevice) }
            return
        }
        _state.update { it.copy(place = null, isResolving = true, isAtDeviceLocation = isAtDevice) }
        center.value = point
    }

    private suspend fun describe(point: GeoPoint) {
        val result = describeLocation(point)
        // A place picked meanwhile wins over the lookup.
        if (!_state.value.isResolving) return
        when (result) {
            is AppResult.Success -> _state.update { it.copy(place = result.data, isResolving = false) }
            is AppResult.Failure -> {
                // The coordinates can still be sent without a name.
                _state.update { it.copy(isResolving = false) }
                if (result.error == LocationError.Network) emit(LocationPickerEffect.ShowLocationError(result.error))
            }
        }
    }

    private fun search(query: String) {
        if (query.isBlank()) return
        searchJob?.cancel()
        _state.update { it.copy(isSearching = true) }
        searchJob = viewModelScope.launch {
            when (val result = searchPlaces(query)) {
                is AppResult.Success ->
                    _state.update { it.copy(results = result.data.toImmutableList(), isSearching = false, hasSearched = true) }
                is AppResult.Failure -> {
                    _state.update { it.copy(isSearching = false) }
                    emit(LocationPickerEffect.ShowLocationError(result.error))
                }
            }
        }
    }

    private fun locate() {
        if (locateJob?.isActive == true) return
        _state.update { it.copy(isLocating = true) }
        locateJob = viewModelScope.launch {
            try {
                when (val result = getCurrentLocation()) {
                    is AppResult.Success -> {
                        _state.update { it.copy(deviceLocation = result.data) }
                        emit(LocationPickerEffect.MoveCamera(result.data, fly = true))
                    }
                    is AppResult.Failure -> emit(LocationPickerEffect.ShowLocationError(result.error))
                }
            } finally {
                _state.update { it.copy(isLocating = false) }
            }
        }
    }

    private fun send(point: GeoPoint) {
        if (hasSent) return
        // The place is cleared whenever the map moves, so it always describes the pin.
        val place = _state.value.place
        val draft = MessageDraft.Location(point = point, label = place?.let { it.address ?: it.name })
        when (val result = sendMessage(conversationId, draft)) {
            is AppResult.Success -> {
                hasSent = true
                emit(LocationPickerEffect.Sent)
            }
            is AppResult.Failure -> emit(LocationPickerEffect.ShowMessageError(result.error))
        }
    }

    private fun emit(effect: LocationPickerEffect) {
        _effects.trySend(effect)
    }

    private companion object {
        const val DESCRIBE_DEBOUNCE_MILLIS = 1_000L

        /** About a metre: the same spot. */
        const val SAME_SPOT_DEGREES = 0.00001

        /** Within a few steps of the device: "your location", not a spot next to it. */
        const val AT_DEVICE_METRES = 25.0
    }

    private fun GeoPoint.isNear(other: GeoPoint): Boolean =
        abs(latitude - other.latitude) < SAME_SPOT_DEGREES && abs(longitude - other.longitude) < SAME_SPOT_DEGREES
}
