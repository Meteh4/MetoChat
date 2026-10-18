@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.Place
import com.metoly.metochat.core.model.message.MessageError
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * @property place what is under the pin, `null` while unknown or when nothing is named there.
 * @property isResolving the place under the pin is being looked up.
 * @property results search results; shown over the map while not empty.
 * @property canLocateDevice the "my location" button is shown.
 * @property deviceLocation where the device was last found, `null` until located: the blue dot.
 * @property isAtDeviceLocation the pin is on the device, give or take a few steps.
 */
@Immutable
@Serializable
internal data class LocationPickerUiState(
    val place: Place? = null,
    val isResolving: Boolean = false,
    val results: ImmutableList<Place> = persistentListOf(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val canLocateDevice: Boolean = false,
    val isLocating: Boolean = false,
    val deviceLocation: GeoPoint? = null,
    val isAtDeviceLocation: Boolean = false,
)

@Serializable
internal sealed interface LocationPickerAction {

    /** The map stopped or moved; [center] is under the pin. */
    @Serializable
    data class CenterChanged(val center: GeoPoint) : LocationPickerAction

    /** The user submitted a search (never sent while typing: Nominatim forbids autocomplete). */
    @Serializable
    data class Search(val query: String) : LocationPickerAction

    @Serializable
    data object ClearSearch : LocationPickerAction

    @Serializable
    data class SelectPlace(val place: Place) : LocationPickerAction

    /** Move to the device location; the permission is already granted. */
    @Serializable
    data object LocateDevice : LocationPickerAction

    @Serializable
    data object LocationPermissionDenied : LocationPickerAction

    /** Send the location under the pin. */
    @Serializable
    data class Send(val center: GeoPoint) : LocationPickerAction
}

@Serializable
internal sealed interface LocationPickerEffect {

    /** Bring the camera to [center]; [fly] glides there when it is near (a re-centre), else it jumps. */
    @Serializable
    data class MoveCamera(val center: GeoPoint, val fly: Boolean = false) : LocationPickerEffect

    @Serializable
    data class ShowLocationError(val error: LocationError) : LocationPickerEffect

    @Serializable
    data class ShowMessageError(val error: MessageError) : LocationPickerEffect

    /** The location message is on its way; close the picker. */
    @Serializable
    data object Sent : LocationPickerEffect
}
