@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_confirmation_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_delivery_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_decryption_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_error_key_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_error_key_untrusted
import com.metoly.metochat.feature.chat.impl.resources.chat_error_file_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_long
import com.metoly.metochat.feature.chat.impl.resources.chat_error_history_before_device
import com.metoly.metochat.feature.chat.impl.resources.chat_error_group_unresolved
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_many_files
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_video_too_large_as_picked
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** The pure resource half of `messageErrorText`: the format-argument cases must keep their strings. */
class MessageErrorTextTest {

    @Test
    fun `errors with format arguments keep their placeholder resources`() {
        assertEquals(Res.string.chat_error_too_long, MessageError.TooLong(10).textResource())
        assertEquals(Res.string.chat_error_too_many_files, MessageError.TooManyFiles(3).textResource())
        assertEquals(Res.string.chat_error_file_too_large, MessageError.FileTooLarge(1024).textResource())
        assertEquals(
            Res.string.chat_error_video_too_large_as_picked,
            MessageError.VideoTooLargeAsPicked(1024).textResource(),
        )
    }

    @Test
    fun `sealed message explanations distinguish unavailable key mismatch and wrong device`() {
        assertEquals(Res.string.chat_error_key_unavailable, MessageError.KeyUnavailable.textResource())
        assertEquals(Res.string.chat_error_key_untrusted, MessageError.KeyUntrusted.textResource())
        assertEquals(Res.string.chat_error_decryption_failed, MessageError.DecryptionFailed.textResource())
        // P03-047: history that was never this device's is a fourth thing to say, and it must not
        // borrow the wording of a damaged row or of a key that may still arrive.
        assertEquals(Res.string.chat_error_history_before_device, MessageError.HistoryBeforeThisDevice.textResource())
        assertNotEquals(MessageError.KeyUnavailable.textResource(), MessageError.KeyUntrusted.textResource())
        assertNotEquals(MessageError.KeyUntrusted.textResource(), MessageError.DecryptionFailed.textResource())
        assertNotEquals(MessageError.HistoryBeforeThisDevice.textResource(), MessageError.DecryptionFailed.textResource())
    }

    @Test
    fun `a blocked group refusal is not the generic encryption failure`() {
        // P03-048: the user must be able to tell "the group could not be resolved, this stays pending"
        // from "encryption broke". Same no-argument shape, different resource.
        assertEquals(Res.string.chat_error_group_unresolved, MessageError.GroupUnresolved.textResource())
        assertNotEquals(MessageError.GroupUnresolved.textResource(), MessageError.EncryptionFailed.textResource())
    }

    @Test
    fun `actionable message errors keep their own wording`() {
        assertEquals(Res.string.chat_error_network, MessageError.Network.textResource())
        assertEquals(Res.string.chat_error_session_expired, MessageError.SessionExpired.textResource())
        assertEquals(Res.string.chat_error_unknown, MessageError.Blocked.textResource())
        assertEquals(Res.string.chat_error_confirmation_unknown, MessageError.ConfirmationUnknown.textResource())
        assertEquals(Res.string.chat_error_delivery_unknown, MessageError.DeliveryUnknown.textResource())
        assertNotEquals(MessageError.Blocked.textResource(), MessageError.Network.textResource())
    }
}
