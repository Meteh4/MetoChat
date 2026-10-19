@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.location

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.Place
import com.metoly.metochat.core.network.location.dto.PlaceDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaceMappingTest {

    @Test
    fun namedPlaceKeepsItsFullAddress() {
        val dto = PlaceDto(latitude = "41.2867", longitude = "36.33", name = "Atakum", displayName = "Atakum, Samsun, Türkiye")

        assertEquals(Place(GeoPoint(41.2867, 36.33), name = "Atakum", address = "Atakum, Samsun, Türkiye"), dto.toPlace())
    }

    @Test
    fun unnamedPlaceIsNamedAfterTheFirstPartOfItsAddress() {
        val dto = PlaceDto(latitude = "41.0", longitude = "36.0", name = " ", displayName = "12, Cumhuriyet Cd., Samsun")

        assertEquals("12", dto.toPlace()?.name)
    }

    @Test
    fun addressEqualToTheNameIsDropped() {
        val dto = PlaceDto(latitude = "41.0", longitude = "36.0", name = "Samsun", displayName = "Samsun")

        assertNull(dto.toPlace()?.address)
    }

    @Test
    fun resultsWithoutCoordinatesOrNamesAreSkipped() {
        assertNull(PlaceDto(latitude = null, longitude = "36.0", name = "A").toPlace())
        assertNull(PlaceDto(latitude = "x", longitude = "36.0", name = "A").toPlace())
        assertNull(PlaceDto(latitude = "95.0", longitude = "36.0", name = "A").toPlace())
        assertNull(PlaceDto(latitude = "41.0", longitude = "36.0").toPlace())
    }
}
