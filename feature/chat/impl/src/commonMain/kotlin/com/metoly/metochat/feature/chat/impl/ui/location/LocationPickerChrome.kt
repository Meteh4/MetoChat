@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.map.OsmMapState
import com.metoly.metochat.feature.chat.impl.platform.displayCoordinates
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.location_picker_close_search
import com.metoly.metochat.feature.chat.impl.resources.location_picker_resolving
import com.metoly.metochat.feature.chat.impl.resources.location_picker_send
import com.metoly.metochat.feature.chat.impl.resources.location_picker_unnamed
import com.metoly.metochat.feature.chat.impl.resources.location_picker_your_location
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingCard
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import com.metoly.metochat.feature.chat.impl.ui.component.location.DeviceLocationColor
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** How far the bottom chrome travels while it fades in and out: a nudge, not a slide from offscreen. */
private const val BOTTOM_SLIDE_FRACTION = 4

/**
 * Everything floating over the picker's map, as siblings of it so the glass blurs the map. The top
 * row holds the back button and the search pill; under it, while a search is open, sits the
 * results panel, and otherwise sit the map buttons and the card at the bottom. Toasts sit last,
 * above the card (R-COMP-43). The back button closes an open search first.
 */
@Composable
internal fun BoxScope.LocationPickerChrome(
    state: LocationPickerUiState,
    mapState: OsmMapState,
    toastState: MetoToastState,
    searchState: TextFieldState,
    isSearchOpen: Boolean,
    cardHeight: Dp,
    onAction: (LocationPickerAction) -> Unit,
    onLocate: (() -> Unit)?,
    onClose: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchFocusChanged: (isFocused: Boolean) -> Unit,
    onCardHeightChanged: (heightPx: Int) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val focusManager = LocalFocusManager.current
    Column(modifier = Modifier.fillMaxSize()) {
        FloatingTopBar(
            onBack = { if (isSearchOpen) onCloseSearch() else onClose() },
            backLabel = stringResource(
                if (isSearchOpen) Res.string.location_picker_close_search else Res.string.chat_navigate_back,
            ),
        ) {
            PlaceSearchField(
                fieldState = searchState,
                isSearching = state.isSearching,
                onSearch = { query -> onAction(LocationPickerAction.Search(query)) },
                onClear = { onAction(LocationPickerAction.ClearSearch) },
                onFocusChanged = onSearchFocusChanged,
                modifier = Modifier.weight(1f),
            )
        }
        AnimatedVisibility(
            visible = isSearchOpen,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            enter = fadeIn(motion.fastEffectsSpec()),
            exit = fadeOut(motion.fastEffectsSpec()),
        ) {
            PlaceSearchPanel(
                results = state.results,
                panelState = searchPanelState(state.results.size, state.isSearching, state.hasSearched),
                onSelect = { place ->
                    focusManager.clearFocus()
                    onAction(LocationPickerAction.SelectPlace(place))
                },
            )
        }
    }
    AnimatedVisibility(
        visible = !isSearchOpen,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(motion.fastEffectsSpec()) +
            slideInVertically(motion.fastSpatialSpec()) { it / BOTTOM_SLIDE_FRACTION },
        exit = fadeOut(motion.fastEffectsSpec()) +
            slideOutVertically(motion.fastSpatialSpec()) { it / BOTTOM_SLIDE_FRACTION },
    ) {
        Column(horizontalAlignment = Alignment.End) {
            MapControls(
                mapState = mapState,
                isLocating = state.isLocating,
                onLocate = onLocate,
                modifier = Modifier.padding(end = MetoSpacing.md, bottom = MetoSpacing.md),
            )
            PickedPlaceCard(
                state = state,
                mapState = mapState,
                onSend = { onAction(LocationPickerAction.Send(mapState.center)) },
                modifier = Modifier.onSizeChanged { onCardHeightChanged(it.height) },
            )
        }
    }
    MetoToastHost(
        state = toastState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = cardHeight + MetoSpacing.md),
    )
}

/**
 * The card naming what is under the pin. It shows the place's name and address once known,
 * shimmer lines while they are looked up, or the coordinates when nothing is named there, and
 * "Your location" in the device's blue when the pin stands on the device. Under it sits the one
 * button of the screen.
 */
@Composable
private fun PickedPlaceCard(
    state: LocationPickerUiState,
    mapState: OsmMapState,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val place = state.place
    val address = place?.address
    val isAtDevice = state.isAtDeviceLocation
    FloatingCard(modifier = modifier) {
        PlaceHeading(
            icon = if (isAtDevice) MetoIcons.MyLocation else MetoIcons.LocationOn,
            tint = if (isAtDevice) DeviceLocationColor else MetoAttachmentColors.Location,
            title = place?.name ?: stringResource(Res.string.location_picker_unnamed),
            supportingText = when {
                address != null -> address
                // Read only when nothing is named here: by then the map has rested.
                place == null && !state.isResolving ->
                    mapState.center.let { displayCoordinates(it.latitude, it.longitude) }
                else -> null
            },
            caption = stringResource(Res.string.location_picker_your_location).takeIf { isAtDevice },
            isLoading = place == null && state.isResolving,
            loadingDescription = stringResource(Res.string.location_picker_resolving),
        )
        MetoPrimaryButton(
            text = stringResource(Res.string.location_picker_send),
            onClick = onSend,
            modifier = Modifier.fillMaxWidth(),
            icon = { Icon(painter = painterResource(MetoIcons.Send), contentDescription = null) },
        )
    }
}
