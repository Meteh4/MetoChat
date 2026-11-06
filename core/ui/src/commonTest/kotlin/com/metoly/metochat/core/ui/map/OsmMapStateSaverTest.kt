@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What the map saves, and what it accepts back (PROJECT_RULES §11.3): a list that is not the three
 * numbers this version wrote restores **nothing**, so the screen's own centre and zoom are used
 * instead of a crash on the way in.
 */
class OsmMapStateSaverTest {

    @Test
    fun `a saved place comes back where it was left`() {
        val saved = listOf<Any>(41.2867, 36.33, 14.0)

        val restored = OsmMapState.Saver.restore(saved)!!

        assertEquals(41.2867, restored.center.latitude)
        assertEquals(36.33, restored.center.longitude)
        assertEquals(14.0, restored.zoom)
    }

    @Test
    fun `a short or mistyped list restores nothing`() {
        assertNull(OsmMapState.Saver.restore(listOf(41.2867, 36.33)))
        assertNull(OsmMapState.Saver.restore(listOf("41.2867", 36.33, 14.0)))
        assertNull(OsmMapState.Saver.restore(emptyList<Any>()))
    }
}
