@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AvatarPathTest {

    @Test
    fun `the object path is read from a public avatars url`() {
        assertEquals(
            "user-1/photo-1.jpg",
            avatarPathOf("https://abc.supabase.co/storage/v1/object/public/avatars/user-1/photo-1.jpg"),
        )
        assertEquals(
            "user-1/photo-1.jpg",
            avatarPathOf("https://abc.supabase.co/storage/v1/object/public/avatars/user-1/photo-1.jpg?v=2"),
        )
    }

    @Test
    fun `foreign avatar urls are not ours to delete`() {
        assertNull(avatarPathOf("https://lh3.googleusercontent.com/a/photo=s96-c"))
        assertNull(avatarPathOf("https://abc.supabase.co/storage/v1/object/public/chat-media/c/u/m/0.jpg"))
        assertNull(avatarPathOf("https://abc.supabase.co/storage/v1/object/public/avatars/"))
    }
}
