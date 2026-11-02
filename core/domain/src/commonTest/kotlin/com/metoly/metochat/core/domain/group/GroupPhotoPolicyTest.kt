@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class GroupPhotoPolicyTest {
    @Test
    fun onlyPickerOwnedCopiesMayBeDeletedAfterSending() {
        val root = "/app/cache/$PICKED_GROUP_PHOTO_CACHE_DIRECTORY"
        assertTrue(isPickedGroupPhotoCopy("$root/random-uuid/photo.png", root))
        assertFalse(isPickedGroupPhotoCopy("/my/photos/original.png", root))
        assertFalse(isPickedGroupPhotoCopy("content://gallery/image/1", root))
        assertFalse(isPickedGroupPhotoCopy("/random-uuid/photo.png", ""))
        assertFalse(isPickedGroupPhotoCopy(root, root))
        assertFalse(isPickedGroupPhotoCopy("$root/random-uuid", root))
        assertFalse(isPickedGroupPhotoCopy("${root}2/random-uuid/photo.png", root))
        assertFalse(isPickedGroupPhotoCopy("$root/random-uuid/../original.png", root))
        assertFalse(isPickedGroupPhotoCopy("$root/../other/photo.png", root))
        assertFalse(isPickedGroupPhotoCopy("$root/random-uuid/subfolder/photo.png", root))
        val windows = "C:\\App\\Cache\\$PICKED_GROUP_PHOTO_CACHE_DIRECTORY"
        assertTrue(isPickedGroupPhotoCopy("$windows\\random-uuid\\photo.png", windows))
        assertFalse(isPickedGroupPhotoCopy("$windows\\random-uuid\\..\\original.png", windows))
    }
}
