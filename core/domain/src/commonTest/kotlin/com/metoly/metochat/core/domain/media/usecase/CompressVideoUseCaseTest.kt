@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.domain.media.video.NoVideoCompressor
import com.metoly.metochat.core.domain.media.video.VideoCompressor
import com.metoly.metochat.core.domain.validation.MessageLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The limit that follows from what a device can do (ADR 0043): a video that cannot be reduced must
 * fit the upload limit already, one that can is reduced to fit it.
 */
class CompressVideoUseCaseTest {

    @Test
    fun aDeviceWithoutAVideoEncoderSendsTheFileAsPicked() {
        val useCase = CompressVideoUseCase(NoVideoCompressor)

        assertFalse(useCase.isSupported)
        assertEquals(MessageLimits.MAX_FILE_BYTES, useCase.maxSourceBytes)
    }

    @Test
    fun aDeviceThatReducesVideosAcceptsTheSourceLimit() {
        val useCase = CompressVideoUseCase(Compressing)

        assertTrue(useCase.isSupported)
        assertEquals(MessageLimits.MAX_VIDEO_SOURCE_BYTES, useCase.maxSourceBytes)
    }

    private object Compressing : VideoCompressor {
        override val isSupported: Boolean = true
    }
}
