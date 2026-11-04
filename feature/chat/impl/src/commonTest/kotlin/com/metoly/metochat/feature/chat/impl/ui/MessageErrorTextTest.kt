@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_archive_erasure_pending
import com.metoly.metochat.feature.chat.impl.resources.chat_error_confirmation_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_file_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_long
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
    fun `actionable message errors keep their own wording`() {
        assertEquals(Res.string.chat_error_network, MessageError.Network.textResource())
        assertEquals(Res.string.chat_error_session_expired, MessageError.SessionExpired.textResource())
        assertEquals(Res.string.chat_error_unknown, MessageError.Blocked.textResource())
        assertEquals(Res.string.chat_error_confirmation_unknown, MessageError.ConfirmationUnknown.textResource())
        assertEquals(Res.string.chat_archive_erasure_pending, MessageError.ArchiveErasurePending.textResource())
        assertNotEquals(MessageError.ArchiveErasurePending.textResource(),
            MessageError.ConfirmationUnknown.textResource())
        assertNotEquals(MessageError.Blocked.textResource(), MessageError.Network.textResource())
    }
}
