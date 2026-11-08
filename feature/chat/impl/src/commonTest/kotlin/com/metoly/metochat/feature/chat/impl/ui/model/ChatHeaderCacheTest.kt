@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChatHeaderCacheTest {

    /** Stands in for ConversationPreview and the online-user set, so no real models are needed. */
    private data class Preview(val id: String)
    private data class Online(val ids: Set<String>)

    private fun eager(preview: Preview?, online: Online, viewerId: UserId?): ChatPeerUi? =
        preview?.let {
            ChatPeerUi(
                title = it.id,
                handle = "@${it.id}",
                avatarUrl = null,
                isGroup = true,
                memberCount = online.ids.size + 1,
                onlineMemberCount = online.ids.count { id -> id != viewerId?.value },
            )
        }

    @Test
    fun theFirstFrameComputesExactlyOnce() {
        var calls = 0
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId ->
            calls++
            eager(preview, online, viewerId)
        }
        val preview = Preview("weekend")
        val online = Online(setOf("u2"))

        assertEquals(eager(preview, online, UserId("u1")), cache.of(preview, online, UserId("u1")))
        assertEquals(1, calls)
    }

    @Test
    fun unrelatedEmissionsReuseTheExactSameHeader() {
        var calls = 0
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId ->
            calls++
            eager(preview, online, viewerId)
        }
        val preview = Preview("weekend")
        val online = Online(setOf("u2", "u3"))
        val first = cache.of(preview, online, UserId("u1"))

        // Typing, uploads, polls and message actions do not change preview, online set or viewer.
        repeat(25) { assertSame(first, cache.of(preview, online, UserId("u1"))) }
        assertEquals(1, calls)
    }

    @Test
    fun aNewOnlineSetInstanceInvalidatesTheHeader() {
        var calls = 0
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId ->
            calls++
            eager(preview, online, viewerId)
        }
        val preview = Preview("weekend")
        val first = cache.of(preview, Online(setOf("u2")), UserId("u1"))
        val presenceChanged = cache.of(preview, Online(setOf("u2", "u3")), UserId("u1"))

        assertNotSame(first, presenceChanged)
        assertEquals(2, presenceChanged?.onlineMemberCount)
        assertEquals(2, calls)
    }

    @Test
    fun aNewPreviewInstanceInvalidatesEvenWithEqualContent() {
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId -> eager(preview, online, viewerId) }
        val online = Online(setOf("u2"))
        val first = cache.of(Preview("weekend"), online, UserId("u1"))
        val rebuilt = cache.of(Preview("weekend"), online, UserId("u1"))

        assertNotSame(first, rebuilt)
        assertEquals(first, rebuilt)
    }

    @Test
    fun aChangedViewerIdInvalidatesTheHeader() {
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId -> eager(preview, online, viewerId) }
        val preview = Preview("weekend")
        val online = Online(setOf("u1", "u2"))
        val first = cache.of(preview, online, UserId("u1"))
        val switched = cache.of(preview, online, UserId("u3"))

        assertNotSame(first, switched)
        assertEquals(2, switched?.onlineMemberCount)
    }

    @Test
    fun anEqualButFreshViewerIdIsStillACacheHit() {
        var calls = 0
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId ->
            calls++
            eager(preview, online, viewerId)
        }
        val preview = Preview("weekend")
        val online = Online(setOf("u2"))
        val first = cache.of(preview, online, UserId("u1"))

        assertSame(first, cache.of(preview, online, UserId("u1")))
        assertEquals(1, calls)
    }

    @Test
    fun aNullPreviewIsCachedAsNull() {
        var calls = 0
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId ->
            calls++
            eager(preview, online, viewerId)
        }
        val online = Online(emptySet())

        assertNull(cache.of(null, online, UserId("u1")))
        repeat(8) { assertNull(cache.of(null, online, UserId("u1"))) }
        assertEquals(1, calls)
    }

    @Test
    fun onlyTheLastFrameIsRemembered() {
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId -> eager(preview, online, viewerId) }
        val preview = Preview("weekend")
        val a = Online(setOf("u2"))
        val b = Online(setOf("u2", "u3"))
        val group = cache.of(preview, a, UserId("u1"))

        assertNull(cache.of(null, a, UserId("u1")))
        val restored = cache.of(preview, b, UserId("u1"))
        assertNotSame(group, restored)
        assertEquals(2, restored?.onlineMemberCount)
        assertSame(restored, cache.of(preview, b, UserId("u1")))
    }

    @Test
    fun randomizedSequencesMatchAnEagerDerivation() {
        var calls = 0
        val cache = ChatHeaderCache<Preview, Online> { preview, online, viewerId ->
            calls++
            eager(preview, online, viewerId)
        }
        var preview: Preview? = Preview("weekend")
        var online = Online(setOf("u2"))
        var viewer: UserId? = UserId("u1")

        repeat(2_000) { index ->
            when (index % 9) {
                0 -> viewer = if (viewer == null) UserId("u1") else null
                1 -> viewer = UserId("u${index % 4}")
                2 -> online = Online(setOf("u${index % 5}"))
                3 -> preview = null
                4 -> preview = Preview("g${index % 5}")
                5 -> online = Online(setOf("u2"))       // new instance, same content
                // 6..8: an unrelated emission, nothing changes
            }
            assertEquals(eager(preview, online, viewer), cache.of(preview, online, viewer), "frame $index")
        }
        assertTrue(calls < 2_000, "unrelated frames must not rebuild the header")
    }
}
