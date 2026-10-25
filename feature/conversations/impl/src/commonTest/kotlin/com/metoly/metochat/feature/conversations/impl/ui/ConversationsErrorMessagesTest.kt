@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_archive_failed
import com.metoly.metochat.feature.conversations.impl.resources.conversations_error_unknown
import com.metoly.metochat.feature.conversations.impl.resources.conversations_pin_failed
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ADR 0029 §3: the conversations tab was already generic before the amendment. These guard all
 * three of its failure mappers (load/delete, pin, archive) against a future block-specific string.
 */
class ConversationsErrorMessagesTest {

    @Test
    fun `a load or delete failure caused by a block reads like an unknown failure`() {
        assertEquals(Res.string.conversations_error_unknown, ConversationError.Blocked.message())
        assertEquals(ConversationError.Unknown.message(), ConversationError.Blocked.message())
    }

    @Test
    fun `a pin or archive failure caused by a block reads like an unknown failure`() {
        assertEquals(Res.string.conversations_pin_failed, ConversationError.Blocked.pinMessage())
        assertEquals(ConversationError.Unknown.pinMessage(), ConversationError.Blocked.pinMessage())
        assertEquals(Res.string.conversations_archive_failed, ConversationError.Blocked.archiveMessage())
        assertEquals(ConversationError.Unknown.archiveMessage(), ConversationError.Blocked.archiveMessage())
    }
}
