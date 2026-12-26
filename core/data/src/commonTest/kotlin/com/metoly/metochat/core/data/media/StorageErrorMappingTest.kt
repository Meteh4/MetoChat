@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.data.message.toMessageError
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.media.StorageRejectedException
import com.metoly.metochat.core.network.media.StorageRejectedException.Reason
import kotlin.test.Test
import kotlin.test.assertEquals

class StorageErrorMappingTest {

    private fun rejected(reason: Reason) = StorageRejectedException(reason, path = "c/u/m/0.jpg")

    @Test
    fun uploadRejectionsBecomeMessageErrors() {
        assertEquals(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES), rejected(Reason.TooLarge).toMessageError())
        assertEquals(MessageError.UnsupportedFile, rejected(Reason.UnsupportedType).toMessageError())
        assertEquals(MessageError.SessionExpired, rejected(Reason.Unauthorized).toMessageError())
    }

    @Test
    fun readRejectionsBecomeMediaErrors() {
        assertEquals(MediaError.NotFound, rejected(Reason.NotFound).toMediaError())
        assertEquals(MediaError.SessionExpired, rejected(Reason.Unauthorized).toMediaError())
    }
}
