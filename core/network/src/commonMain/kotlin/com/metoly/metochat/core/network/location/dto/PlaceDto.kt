@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.location.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A Nominatim place (`format=jsonv2`). Coordinates arrive as strings.
 *
 * @property error set instead of the other fields when nothing was found ("Unable to geocode").
 */
@Serializable
public data class PlaceDto(
    @SerialName("lat") val latitude: String? = null,
    @SerialName("lon") val longitude: String? = null,
    @SerialName("name") val name: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("error") val error: String? = null,
)
