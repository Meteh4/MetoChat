@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

class MentionCandidatesCacheTest {

    /** Stands in for ConversationPreview so the cache is tested without a real conversation. */
    private data class Preview(val id: String)

    private fun candidate(name: String) = MentionCandidateUi(
        userId = name,
        name = name,
        handle = "@$name",
        insertName = name,
    )

    private fun eager(preview: Preview?, viewerId: UserId?) =
        if (preview == null) persistentListOf()
        else listOf(candidate(preview.id), candidate(viewerId?.value ?: "none")).toImmutableList()

    @Test
    fun theFirstFrameComputesExactlyOnce() {
        var calls = 0
        val cache = MentionCandidatesCache<Preview> { preview, viewerId ->
            calls++
            eager(preview, viewerId)
        }
        val preview = Preview("weekend")

        assertEquals(eager(preview, UserId("u1")), cache.of(preview, UserId("u1")))
        assertEquals(1, calls)
    }

    @Test
    fun unrelatedEmissionsReuseTheExactSameList() {
        var calls = 0
        val cache = MentionCandidatesCache<Preview> { preview, viewerId ->
            calls++
            eager(preview, viewerId)
        }
        val preview = Preview("weekend")
        val first = cache.of(preview, UserId("u1"))

        // Typing, presence, upload percentages and poll votes do not change preview or viewer.
        repeat(25) { assertSame(first, cache.of(preview, UserId("u1"))) }
        assertEquals(1, calls)
    }

    @Test
    fun anEqualButFreshViewerIdIsStillACacheHit() {
        var calls = 0
        val cache = MentionCandidatesCache<Preview> { _, _ ->
            calls++
            listOf(candidate("a")).toImmutableList()
        }
        val preview = Preview("weekend")
        val first = cache.of(preview, UserId("u1"))

        assertSame(first, cache.of(preview, UserId("u1")))
        assertEquals(1, calls)
    }

    @Test
    fun aChangedViewerIdInvalidatesTheList() {
        val cache = MentionCandidatesCache<Preview> { preview, viewerId -> eager(preview, viewerId) }
        val preview = Preview("weekend")
        val first = cache.of(preview, UserId("u1"))
        val switched = cache.of(preview, UserId("u2"))

        assertNotSame(first, switched)
        assertEquals(eager(preview, UserId("u2")), switched)
    }

    @Test
    fun aNewPreviewInstanceInvalidatesEvenWithEqualContent() {
        val cache = MentionCandidatesCache<Preview> { preview, viewerId -> eager(preview, viewerId) }
        val first = cache.of(Preview("weekend"), UserId("u1"))
        val rebuilt = cache.of(Preview("weekend"), UserId("u1"))

        // The preview is identity-keyed: a new StateFlow value means new group members.
        assertNotSame(first, rebuilt)
        assertEquals(first, rebuilt)
    }

    @Test
    fun aNullPreviewIsCachedAsTheEmptyList() {
        var calls = 0
        val cache = MentionCandidatesCache<Preview> { preview, viewerId ->
            calls++
            eager(preview, viewerId)
        }
        val first = cache.of(null, UserId("u1"))

        assertTrue(first.isEmpty())
        assertSame(persistentListOf<MentionCandidateUi>(), first)
        repeat(8) { assertSame(first, cache.of(null, UserId("u1"))) }
        assertEquals(1, calls)
    }

    @Test
    fun onlyTheLastFrameIsRemembered() {
        val cache = MentionCandidatesCache<Preview> { preview, viewerId -> eager(preview, viewerId) }
        val direct = cache.of(null, null)
        val group = cache.of(Preview("weekend"), UserId("u1"))
        val backToDirect = cache.of(null, null)

        assertNotSame(direct, group)
        assertNotSame(group, backToDirect)
        assertTrue(backToDirect.isEmpty())
    }

    @Test
    fun togglingPreviewAndViewerKeepsResultsCorrect() {
        val cache = MentionCandidatesCache<Preview> { preview, viewerId -> eager(preview, viewerId) }
        val a = Preview("a")
        val b = Preview("b")
        val u1 = UserId("u1")
        val u2 = UserId("u2")

        assertEquals(eager(a, u1), cache.of(a, u1))
        assertEquals(eager(a, u2), cache.of(a, u2))
        assertEquals(eager(b, u2), cache.of(b, u2))
        assertEquals(eager(a, u2), cache.of(a, u2))
        assertEquals(eager(null, u2), cache.of(null, u2))
    }

    @Test
    fun randomizedSequencesMatchAnEagerDerivation() {
        var calls = 0
        val cache = MentionCandidatesCache<Preview> { preview, viewerId ->
            calls++
            eager(preview, viewerId)
        }
        var preview: Preview? = null
        var viewer: UserId? = null

        repeat(2_000) { index ->
            when (index % 9) {
                0 -> viewer = if (viewer == null) UserId("u1") else null
                1 -> viewer = UserId("u${index % 4}")
                2 -> preview = Preview("g${index % 5}")
                3 -> preview = null
                4 -> preview = Preview("g${index % 5}")   // new instance, same content
                // 5..8: an unrelated emission, nothing changes
            }
            assertEquals(eager(preview, viewer), cache.of(preview, viewer), "frame $index")
        }
        assertTrue(calls < 2_000, "unrelated frames must not re-derive the member list")
    }
}
