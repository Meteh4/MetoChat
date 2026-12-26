@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import kotlin.test.Test
import kotlin.test.assertEquals

class MapLinksTest {

    @Test
    fun coordinatesHaveSixDecimalsAndNoExponent() {
        assertEquals("41.286700", coordinate(41.2867))
        assertEquals("0.000010", coordinate(0.00001))
        assertEquals("-0.500000", coordinate(-0.5))
        assertEquals("-122.419400", coordinate(-122.4194))
    }

    @Test
    fun webMapLinkPointsAtTheLocation() {
        assertEquals(
            "https://www.openstreetmap.org/?mlat=41.286700&mlon=36.330000#map=16/41.286700/36.330000",
            openStreetMapUrl(41.2867, 36.33),
        )
    }

    @Test
    fun labelsArePercentEncoded() {
        assertEquals("Caf%C3%A9%20%26%20Bar%20%28Samsun%29", percentEncode("Café & Bar (Samsun)"))
        assertEquals("a-b_c.d~e", percentEncode("a-b_c.d~e"))
    }
}
