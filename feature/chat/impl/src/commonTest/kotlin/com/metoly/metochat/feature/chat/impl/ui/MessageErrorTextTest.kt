@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_long
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * ADR 0029 §3: the sender of a refused message must not be able to tell a block from any other
 * unexplained failure. A dedicated "blocked" string would be a differential oracle even with
 * generic wording, so [MessageError.Blocked] resolves to exactly the resource of [MessageError.Unknown].
 */
class MessageErrorTextTest {

    @Test
    fun `a blocked send uses the same wording as an unknown failure`() {
        assertEquals(Res.string.chat_error_unknown, MessageError.Blocked.textResource())
        assertEquals(MessageError.Unknown.textResource(), MessageError.Blocked.textResource())
    }

    @Test
    fun `actionable message errors keep their own wording`() {
        assertEquals(Res.string.chat_error_network, MessageError.Network.textResource())
        assertEquals(Res.string.chat_error_session_expired, MessageError.SessionExpired.textResource())
        assertEquals(Res.string.chat_error_too_long, MessageError.TooLong(10).textResource())
        assertNotEquals(MessageError.Blocked.textResource(), MessageError.Network.textResource())
    }
}
