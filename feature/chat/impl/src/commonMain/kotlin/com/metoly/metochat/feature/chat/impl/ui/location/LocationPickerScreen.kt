package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.Place
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.map.OsmMap
import com.metoly.metochat.core.ui.map.OsmMapState
import com.metoly.metochat.core.ui.map.rememberOsmMapState
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.location_error_disabled
import com.metoly.metochat.feature.chat.impl.resources.location_error_network
import com.metoly.metochat.feature.chat.impl.resources.location_error_permission
import com.metoly.metochat.feature.chat.impl.resources.location_error_unavailable
import com.metoly.metochat.feature.chat.impl.resources.location_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.location_picker_clear_search
import com.metoly.metochat.feature.chat.impl.resources.location_picker_no_results
import com.metoly.metochat.feature.chat.impl.resources.location_picker_resolving
import com.metoly.metochat.feature.chat.impl.resources.location_picker_search_placeholder
import com.metoly.metochat.feature.chat.impl.resources.location_picker_send
import com.metoly.metochat.feature.chat.impl.resources.location_picker_title
import com.metoly.metochat.feature.chat.impl.resources.location_picker_unnamed
import com.metoly.metochat.feature.chat.impl.ui.component.location.MapPin
import com.metoly.metochat.feature.chat.impl.ui.messageErrorText
import kotlin.math.max
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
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
            is LocationPickerEffect.MoveCamera ->
                mapState.moveTo(effect.center, zoom = max(mapState.zoom, OsmMapState.STREET_ZOOM))
            is LocationPickerEffect.ShowLocationError -> scope.launch { toastState.show(effect.error.message(), MetoToastKind.Error) }
            is LocationPickerEffect.ShowMessageError -> scope.launch { toastState.show(messageErrorText(effect.error), MetoToastKind.Error) }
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
 * Choosing a location to send: a map with a fixed pin in the middle (move the map under it), the
 * address of that spot, place search and the device location.
 */
@OptIn(ExperimentalMaterial3Api::class)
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

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.location_picker_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painter = painterResource(MetoIcons.ArrowBack), contentDescription = stringResource(Res.string.chat_navigate_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            SearchField(state = searchState, isSearching = state.isSearching, onAction = onAction)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                OsmMap(state = mapState, modifier = Modifier.fillMaxSize()) {
                    MapPin(modifier = Modifier.align(Alignment.Center))
                    MapControls(
                        mapState = mapState,
                        isLocating = state.isLocating,
                        onLocate = onLocate,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = MetoSpacing.md, bottom = MetoSpacing.xxl),
                    )
                }
                if (state.results.isNotEmpty() || state.hasSearched) {
                    SearchResults(results = state.results, onSelect = { onAction(LocationPickerAction.SelectPlace(it)) })
                }
                MetoToastHost(state = toastState, modifier = Modifier.align(Alignment.BottomCenter).padding(MetoSpacing.md))
            }
            SelectionPanel(
                state = state,
                onSend = { onAction(LocationPickerAction.Send(mapState.center)) },
            )
        }
    }
}

@Composable
private fun SearchField(state: TextFieldState, isSearching: Boolean, onAction: (LocationPickerAction) -> Unit) {
    val focusManager = LocalFocusManager.current
    Column(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            state = state,
            placeholder = { Text(stringResource(Res.string.location_picker_search_placeholder)) },
            leadingIcon = { Icon(painter = painterResource(MetoIcons.Search), contentDescription = null) },
            trailingIcon = {
                if (state.text.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            state.clearText()
                            onAction(LocationPickerAction.ClearSearch)
                        },
                    ) {
                        Icon(painter = painterResource(MetoIcons.Close), contentDescription = stringResource(Res.string.location_picker_clear_search))
                    }
                }
            },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = {
                focusManager.clearFocus()
                onAction(LocationPickerAction.Search(state.text.toString()))
            },
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        )
        if (isSearching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun SearchResults(results: List<Place>, onSelect: (Place) -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        if (results.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(MetoSpacing.xl), contentAlignment = Alignment.TopCenter) {
                Text(
                    text = stringResource(Res.string.location_picker_no_results),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items = results, key = { "${it.point.latitude},${it.point.longitude},${it.name}" }) { place ->
                    ListItem(
                        headlineContent = { Text(place.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = place.address?.let { address -> placeAddress(address) },
                        leadingContent = { Icon(painter = painterResource(MetoIcons.LocationOn), contentDescription = null) },
                        modifier = Modifier.clickable { onSelect(place) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

private fun placeAddress(address: String): @Composable () -> Unit = {
    Text(address, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** What is under the pin and the send button. */
@Composable
private fun SelectionPanel(state: LocationPickerUiState, onSend: () -> Unit) {
    Surface(tonalElevation = MetoSpacing.xxs) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            val place = state.place
            Text(
                text = when {
                    place != null -> place.name
                    state.isResolving -> stringResource(Res.string.location_picker_resolving)
                    else -> stringResource(Res.string.location_picker_unnamed)
                },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            place?.address?.let { address ->
                Text(
                    text = address,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(onClick = onSend, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.location_picker_send))
            }
        }
    }
}

private suspend fun LocationError.message(): String = when (this) {
    LocationError.PermissionDenied -> getString(Res.string.location_error_permission)
    LocationError.Disabled -> getString(Res.string.location_error_disabled)
    LocationError.Unavailable -> getString(Res.string.location_error_unavailable)
    LocationError.Network -> getString(Res.string.location_error_network)
    LocationError.Unknown -> getString(Res.string.location_error_unknown)
}
