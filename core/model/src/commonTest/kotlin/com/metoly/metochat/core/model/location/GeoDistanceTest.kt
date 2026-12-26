@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.location

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeoDistanceTest {

    @Test
    fun theSameSpotIsNoDistanceAway() {
        val samsun = GeoPoint(41.2867, 36.33)

        assertEquals(0.0, samsun.distanceTo(samsun))
    }

    @Test
    fun aDegreeOfLatitudeIsAboutOneHundredAndElevenKilometres() {
        val distance = GeoPoint(0.0, 0.0).distanceTo(GeoPoint(1.0, 0.0))

        assertTrue(abs(distance - 111_195.0) < 50.0, "Expected about 111 km but was $distance m")
    }

    @Test
    fun istanbulToAnkaraIsAboutThreeHundredAndFiftyKilometres() {
        val istanbul = GeoPoint(41.0082, 28.9784)
        val ankara = GeoPoint(39.9334, 32.8597)

        val distance = istanbul.distanceTo(ankara)

        assertTrue(distance in 348_000.0..351_000.0, "Expected about 349 km but was $distance m")
        assertEquals(distance, ankara.distanceTo(istanbul))
    }

    @Test
    fun aFewMetresApartIsMeasuredNotRoundedAway() {
        val here = GeoPoint(41.2867, 36.33)
        val tenMetresNorth = GeoPoint(41.2867 + 0.00009, 36.33)

        val distance = here.distanceTo(tenMetresNorth)

        assertTrue(distance in 9.0..11.0, "Expected about 10 m but was $distance m")
    }
}
