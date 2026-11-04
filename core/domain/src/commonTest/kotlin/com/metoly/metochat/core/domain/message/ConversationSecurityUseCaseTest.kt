package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.domain.message.usecase.ConversationSecurityUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Search and link previews must use the local E2EE route, not a comparison badge. */
class ConversationSecurityUseCaseTest {
    @Test
    fun aPendingEncryptedChatRemainsLocalEvenBeforeTheFirstPeerKeyIsPinned() = runTest {
        var sealed = false
        val security = ConversationSecurityUseCase(object : E2eeDeviceKeys {
            override suspend fun isEndToEnd(conversationId: ConversationId): Boolean = sealed
        })
        val chat = ConversationId("pending-chat")
        assertFalse(security.isEndToEnd(chat))
        sealed = true
        assertTrue(security.isEndToEnd(chat), "a designated E2EE chat must never use plaintext search")
    }
}
