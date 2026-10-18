@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.map.OsmMap
import com.metoly.metochat.core.ui.map.OsmMapMarker
import com.metoly.metochat.core.ui.map.OsmMapState
import com.metoly.metochat.core.ui.map.rememberOsmMapState
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_error_disabled
import com.metoly.metochat.feature.chat.impl.resources.location_error_network
import com.metoly.metochat.feature.chat.impl.resources.location_error_permission
import com.metoly.metochat.feature.chat.impl.resources.location_error_unavailable
import com.metoly.metochat.feature.chat.impl.resources.location_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.location_picker_title
import com.metoly.metochat.feature.chat.impl.ui.component.location.DeviceLocationDot
import com.metoly.metochat.feature.chat.impl.ui.component.location.MapPin
import com.metoly.metochat.feature.chat.impl.ui.messageErrorText
import kotlin.math.max
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Where the map starts before the device location is known: the whole world. */
private val WorldCenter = GeoPoint(latitude = 30.0, longitude = 15.0)
private const val WORLD_ZOOM = 2.0

@Composable
internal fun LocationPickerDestination(
    conversationId: String,
    onClose: () -> Unit,
    viewModel: LocationPickerViewModel = koinViewModel { parametersOf(conversationId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val mapState = rememberOsmMapState(initialCenter = WorldCenter, initialZoom = WORLD_ZOOM)
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val onAction: (LocationPickerAction) -> Unit = remember(viewModel) { viewModel::onAction }
    val requestLocation = rememberPermissionRequest(AppPermission.Location) { granted ->
        onAction(if (granted) LocationPickerAction.LocateDevice else LocationPickerAction.LocationPermissionDenied)
    }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is LocationPickerEffect.MoveCamera -> {
                val zoom = max(mapState.zoom, OsmMapState.STREET_ZOOM)
                if (effect.fly) {
                    scope.launch { mapState.animateTo(effect.center, zoom) }
                } else {
                    mapState.moveTo(effect.center, zoom)
                }
            }
            is LocationPickerEffect.ShowLocationError -> scope.launch {
                toastState.show(effect.error.message(), MetoToastKind.Error)
            }
            is LocationPickerEffect.ShowMessageError -> scope.launch {
                toastState.show(messageErrorText(effect.error), MetoToastKind.Error)
            }
            LocationPickerEffect.Sent -> onClose()
        }
    }
    // Like other messengers, start at the user's position (asking for the permission once).
    var askedOnOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!askedOnOpen && state.canLocateDevice) {
            askedOnOpen = true
            requestLocation()
        }
    }

    LocationPickerScreen(
        state = state,
        mapState = mapState,
        toastState = toastState,
        onAction = onAction,
        onLocate = requestLocation.takeIf { state.canLocateDevice },
        onClose = onClose,
    )
}

/**
 * Choosing a location to send: a full-bleed map with a pin fixed in the middle (move the map
 * under it; the pin lifts while the map moves and drops when it rests), the device's blue dot,
 * and floating glass chrome over the map, which is the backdrop it blurs. The back button and the
 * search pill sit at the top; the zoom and locate buttons and the card naming the pinned place
 * sit at the bottom. Searching replaces the map with an opaque results panel under the pill; the
 * system back gesture closes that panel before it closes the screen.
 */
@Composable
internal fun LocationPickerScreen(
    state: LocationPickerUiState,
    mapState: OsmMapState,
    toastState: MetoToastState,
    onAction: (LocationPickerAction) -> Unit,
    onLocate: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    searchState: TextFieldState = rememberTextFieldState(),
) {
    LaunchedEffect(mapState) {
        snapshotFlow { mapState.center }.collect { onAction(LocationPickerAction.CenterChanged(it)) }
    }
    val backdrop = rememberMetoBackdropState()
    val focusManager = LocalFocusManager.current
    var isSearchFocused by remember { mutableStateOf(false) }
    val isSearchOpen = isSearchFocused || state.results.isNotEmpty() || state.hasSearched
    val closeSearch = {
        focusManager.clearFocus()
        searchState.clearText()
        onAction(LocationPickerAction.ClearSearch)
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = isSearchOpen,
        onBackCompleted = closeSearch,
    )
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val cardHeight = with(LocalDensity.current) { cardHeightPx.toDp() }
    val title = stringResource(Res.string.location_picker_title)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            // The screen has no visible title (the search pill takes the top row); it is announced.
            .semantics { paneTitle = title },
    ) {
        // The map is the backdrop of all the glass over it, so the glass is a sibling, never a child.
        Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
            OsmMap(
                state = mapState,
                modifier = Modifier.fillMaxSize(),
                attributionInsets = PaddingValues(bottom = cardHeight),
            ) {
                state.deviceLocation?.let { device ->
                    OsmMapMarker(state = mapState, point = device) { DeviceLocationDot() }
                }
                CenterPin(mapState = mapState, modifier = Modifier.align(Alignment.Center))
            }
        }
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            LocationPickerChrome(
                state = state,
                mapState = mapState,
                toastState = toastState,
                searchState = searchState,
                isSearchOpen = isSearchOpen,
                cardHeight = cardHeight,
                onAction = onAction,
                onLocate = onLocate,
                onClose = onClose,
                onCloseSearch = closeSearch,
                onSearchFocusChanged = { isSearchFocused = it },
                onCardHeightChanged = { cardHeightPx = it },
            )
        }
    }
}

/**
 * The pin in the middle of the picker. Only this reads whether the map is moving, so the lift
 * and the drop never recompose the screen; the drop is felt as a selection tick.
 */
@Composable
private fun CenterPin(mapState: OsmMapState, modifier: Modifier = Modifier) {
    val haptics = rememberMetoHaptics()
    LaunchedEffect(mapState) {
        snapshotFlow { mapState.isMoving }
            .drop(1)
            .filter { isMoving -> !isMoving }
            .collect { haptics.selectionChanged() }
    }
    MapPin(modifier = modifier, lifted = mapState.isMoving)
}

internal suspend fun LocationError.message(): String = when (this) {
    LocationError.PermissionDenied -> getString(Res.string.location_error_permission)
    LocationError.Disabled -> getString(Res.string.location_error_disabled)
    LocationError.Unavailable -> getString(Res.string.location_error_unavailable)
    LocationError.Network -> getString(Res.string.location_error_network)
    LocationError.Unknown -> getString(Res.string.location_error_unknown)
}
