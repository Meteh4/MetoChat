@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.fake

import com.metoly.metochat.core.database.entity.MessageEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** The widget's in-memory DAO fixtures must obey the same ordering and privacy filters as Room. */
class FakeWidgetDaosTest {

    @Test
    fun conversationsIncludeArchivedAndGroupChatsInPinnedActivityOrder() = runTest {
        val dao = FakeConversationDao()
        dao.store("direct", activityMicros = 30)
        dao.store("group", activityMicros = 40, kind = "group")
        dao.store("archived", activityMicros = 10, pinnedAtMicros = 5, archivedAtMicros = 1)

        assertEquals(
            listOf("archived", "group", "direct"),
            dao.observeWidgetConversations().first().map { it.id },
        )
    }

    @Test
    fun recentIncomingExcludesOwnAndSealedRowsBeforeBalancingAcrossChats() = runTest {
        val dao = FakeMessageDao()
        dao.upsert(
            listOf(
                row("a-1", "a", "peer", 90),
                row("a-2", "a", "peer", 80),
                row("a-3", "a", "peer", 70),
                row("b-1", "b", "peer", 60),
                row("b-2", "b", "peer", 50),
                row("own", "b", "me", 110),
                row("sealed", "b", "peer", 100, isEncrypted = true),
            ),
        )

        assertEquals(
            listOf("a-1", "a-2", "b-1"),
            dao.observeRecentIncomingBalanced(viewerId = "me", perChat = 2, limit = 3)
                .first().map { it.id },
        )
        // Tie-breaking by id is part of both the global order and the per-chat rank.
        dao.upsert(listOf(row("b-3", "b", "peer", 60)))
        assertEquals(
            listOf("a-1", "a-2", "b-3", "b-1"),
            dao.observeRecentIncomingBalanced(viewerId = "me", perChat = 2, limit = 4)
                .first().map { it.id },
        )
    }

    private fun row(id: String, conversationId: String, senderId: String, sentAtMicros: Long, isEncrypted: Boolean = false) =
        MessageEntity(
            id = id,
            conversationId = conversationId,
            senderId = senderId,
            clientId = "client-$id",
            sentAtMicros = sentAtMicros,
            contentJson = "{}",
            isEncrypted = isEncrypted,
        )
}
