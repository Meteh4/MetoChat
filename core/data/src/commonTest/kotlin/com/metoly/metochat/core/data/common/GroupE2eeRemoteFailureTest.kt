@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import com.metoly.metochat.core.data.message.toMessageError
import com.metoly.metochat.core.model.message.MessageError
import kotlin.test.Test
import kotlin.test.assertEquals

class GroupE2eeRemoteFailureTest {
    @Test
    fun groupKeyRefusalsAreNotTreatedAsNetworkErrors() {
        assertEquals(RemoteFailure.Domain(RemoteErrorCodes.GROUP_E2EE_STALE_EPOCH), postgrestFailure("EG011", 400))
        assertEquals(RemoteFailure.Domain(RemoteErrorCodes.GROUP_E2EE_ALREADY_PUBLISHED), postgrestFailure("EG012", 400))
        assertEquals(RemoteFailure.SessionExpired, postgrestFailure("EG401", 400))
        assertEquals(RemoteFailure.Domain(RemoteErrorCodes.E2EE_INVALID_MESSAGE), postgrestFailure("EE008", 400))
        assertEquals(RemoteFailure.Domain(RemoteErrorCodes.INVALID_MESSAGE), postgrestFailure("MC008", 400))
    }

    @Test
    fun `MLS-only server refusal is an encryption failure not an unknown delivery`() {
        val refusal = postgrestFailure("ML012", 400)
        assertEquals(RemoteFailure.Domain(RemoteErrorCodes.MLS_REQUIRED), refusal)
        assertEquals(MessageError.EncryptionFailed, refusal.toMessageError())
        assertEquals(
            MessageError.ConversationNotFound,
            postgrestFailure("ML006", 400).toMessageError(),
        )
    }
}
