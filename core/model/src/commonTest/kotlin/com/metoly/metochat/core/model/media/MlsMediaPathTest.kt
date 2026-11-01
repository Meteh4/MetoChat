@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MlsMediaPathTest {
    private val conversation = "11111111-1111-1111-1111-111111111111"
    private val sender = "22222222-2222-2222-2222-222222222222"
    private val client = "33333333-3333-3333-3333-333333333333"
    private val path = "mls/$conversation/$sender/$client/0.bin"

    @Test
    fun exactMessagePathCanOnlyBeRoutedToTheCiphertextBucket() {
        assertEquals("mls/$conversation/$sender/$client", MlsMediaPath.folder(conversation, sender, client))
        assertTrue(MlsMediaPath.isForMessage(path, conversation, sender, client))
        assertEquals(path.removePrefix("mls/"), MlsMediaPath.objectNameOrNull(path))
        assertFalse(MlsMediaPath.isForMessage(path, conversation, conversation, client))
    }

    @Test
    fun anMlsPrefixNeverConvertsAnInvalidPathIntoALegacyObject() {
        for (invalid in listOf(
            "mls/$conversation/$sender/$client/../0.bin",
            "mls/$conversation/$sender/$client/0.bin/more",
            "mls/$conversation/$sender/$client/untrusted photo.jpg",
            "mls/not-a-uuid/$sender/$client/0.bin",
            "mls/$conversation/$sender/not-a-uuid/0.bin",
        )) {
            assertNull(MlsMediaPath.objectNameOrNull(invalid))
            assertFalse(MlsMediaPath.isForMessage(invalid, conversation, sender, client))
        }
        assertNull(MlsMediaPath.objectNameOrNull("$conversation/$sender/$client/0.bin"))
    }
}
