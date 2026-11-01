@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.conversation.toConversationError
import com.metoly.metochat.core.data.group.toGroupError
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.LegacyContentDisabledException
import kotlin.test.Test
import kotlin.test.assertEquals

class LegacyContentDisabledExceptionTest {
    @Test
    fun aRetiredEndpointIsReportedAsUnavailableEncryptionRatherThanANetworkError() {
        val refused = LegacyContentDisabledException()
        assertEquals(MessageError.EncryptionFailed, refused.toMessageError())
        assertEquals(GroupError.EncryptionUnavailable, refused.toGroupError())
        assertEquals(ConversationError.EncryptionUnavailable, refused.toConversationError())
    }
}
