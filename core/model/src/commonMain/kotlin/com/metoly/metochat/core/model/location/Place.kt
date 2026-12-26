@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.location

import kotlinx.serialization.Serializable

/**
 * A named location (search result or reverse-geocoded point).
 *
 * @property name short name, e.g. "Samsun Clock Tower".
 * @property address longer description, e.g. "Cumhuriyet Square, İlkadım, Samsun, Türkiye".
 */
@Serializable
public data class Place(
    val point: GeoPoint,
    val name: String,
    val address: String?,
)
