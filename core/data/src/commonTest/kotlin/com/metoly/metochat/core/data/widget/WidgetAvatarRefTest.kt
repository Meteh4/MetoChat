@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetAvatarRefTest {

    @Test
    fun onlyHttpsUrlsWithoutCredentialsAreFetched() {
        assertNotNull(WidgetAvatarRef.publicOrNull("https://cdn.example.test/avatars/a.jpg"))
        assertNull(WidgetAvatarRef.publicOrNull("http://cdn.example.test/avatars/a.jpg"))
        assertNull(WidgetAvatarRef.publicOrNull("file:///etc/passwd"))
        assertNull(WidgetAvatarRef.publicOrNull("https://user:secret@cdn.example.test/a.jpg"))
        assertNull(WidgetAvatarRef.publicOrNull("https://localhost/a.jpg"))
        assertNull(WidgetAvatarRef.publicOrNull("https://127.0.0.1/a.jpg"))
        assertNull(WidgetAvatarRef.publicOrNull("https://[::1]/a.jpg"))
        assertNull(WidgetAvatarRef.publicOrNull("https://printer.local/a.jpg"))
        assertNull(WidgetAvatarRef.publicOrNull(null))
        assertNull(WidgetAvatarRef.publicOrNull("   "))
    }

    @Test
    fun fileNamesAreStableAndNeverContainAPath() {
        val ref = WidgetAvatarRef.Public("https://cdn.example.test/a.jpg")
        assertEquals(ref.fileName, ref.fileName)
        assertTrue(ref.fileName.startsWith(WidgetAvatarRef.FILE_PREFIX))
        assertTrue(ref.fileName.endsWith(WidgetAvatarRef.FILE_SUFFIX))
        assertTrue(!ref.fileName.contains('/'))
    }

    @Test
    fun privateObjectPathsCannotEscapeTheBucket() {
        assertNotNull(WidgetAvatarRef.privateOrNull("groups/42/photo.jpg"))
        assertNull(WidgetAvatarRef.privateOrNull("../secrets/key"))
        assertNull(WidgetAvatarRef.privateOrNull("/etc/passwd"))
        assertNull(WidgetAvatarRef.privateOrNull(null))
    }
}
