@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.map

import com.metoly.metochat.core.model.location.GeoPoint
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebMercatorTest {

    private fun assertClose(expected: Double, actual: Double, tolerance: Double = 1e-9) {
        assertTrue(abs(expected - actual) <= tolerance, "Expected $expected but was $actual")
    }

    @Test
    fun nullIslandIsTheCentreOfTheWorld() {
        val point = WebMercator.project(GeoPoint(0.0, 0.0))

        assertClose(0.5, point.x)
        assertClose(0.5, point.y)
    }

    @Test
    fun cornersOfTheSquareMap() {
        val northWest = WebMercator.project(GeoPoint(WebMercator.MAX_LATITUDE, -180.0))
        val southEast = WebMercator.project(GeoPoint(-WebMercator.MAX_LATITUDE, 180.0))

        assertClose(0.0, northWest.x)
        assertClose(0.0, northWest.y, tolerance = 1e-6)
        assertClose(1.0, southEast.x)
        assertClose(1.0, southEast.y, tolerance = 1e-6)
    }

    @Test
    fun polesAreClampedToTheMap() {
        assertEquals(WebMercator.project(GeoPoint(WebMercator.MAX_LATITUDE, 10.0)), WebMercator.project(GeoPoint(90.0, 10.0)))
    }

    @Test
    fun unprojectReversesProject() {
        val samsun = GeoPoint(latitude = 41.2867, longitude = 36.33)

        val roundTrip = WebMercator.unproject(WebMercator.project(samsun))

        assertClose(samsun.latitude, roundTrip.latitude)
        assertClose(samsun.longitude, roundTrip.longitude)
    }

    @Test
    fun unprojectWrapsAroundTheWorld() {
        val east = WebMercator.unproject(MercatorPoint(x = 1.25, y = 0.5))

        assertClose(-90.0, east.longitude)
        assertClose(0.0, east.latitude)
    }
}
