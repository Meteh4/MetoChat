@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the viewer saves for its per-page rotations (ADR 0066 §10). Android's saved-state registry
 * only holds `Bundle`-storable values, so what a `Saver` returns is the one thing it must get right.
 */
class MediaViewerRotationsTest {

    @Test
    fun `an opened viewer saves a list, never a map`() {
        val saved = flattenRotations(emptyMap())

        assertTrue(saved is List<*>, "saved a ${saved::class.simpleName}")
        assertFalse(saved is Map<*, *>, "the state map's own view is not Bundle-storable")
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `the quarter turns come back as they were`() {
        val rotations = mapOf("photo-a" to 1, "video-b" to 3)

        assertEquals(rotations, rotationsFromSaved(flattenRotations(rotations)))
    }

    @Test
    fun `anything that is not a pair list is ignored instead of crashing`() {
        assertEquals(emptyMap(), rotationsFromSaved(null))
        assertEquals(emptyMap(), rotationsFromSaved("not a list"))
        assertEquals(mapOf("a" to 2), rotationsFromSaved(listOf("a", 2, "b", "two", "c")))
    }
}
