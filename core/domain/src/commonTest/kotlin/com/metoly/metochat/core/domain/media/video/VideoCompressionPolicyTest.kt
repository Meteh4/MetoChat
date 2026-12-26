@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.video

import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.MediaQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoCompressionPolicyTest {

    private fun reencoded(shortSide: Int?, bitsPerSecond: Long?, quality: MediaQuality = MediaQuality.Standard) =
        VideoCompressionPolicy.needsReencoding(shortSide, bitsPerSecond, quality)

    @Test
    fun aVideoLargerThanTheLevelIsReencoded() {
        assertTrue(reencoded(shortSide = 1080, bitsPerSecond = 2_000_000))
        assertFalse(reencoded(shortSide = 1080, bitsPerSecond = 2_000_000, quality = MediaQuality.High))
    }

    @Test
    fun aVideoWithinTheLevelIsSentAsItIs() {
        assertFalse(reencoded(shortSide = 720, bitsPerSecond = 2_800_000))
        assertFalse(reencoded(shortSide = null, bitsPerSecond = null))
    }

    @Test
    fun aVideoWellAboveTheRateIsReencodedEvenWhenSmall() {
        assertTrue(reencoded(shortSide = 720, bitsPerSecond = 12_000_000))
    }

    @Test
    fun estimateUsesTheLevelRateWhenReencodedAndTheOwnRateOtherwise() {
        // 60 s of 4K at 50 Mbit/s: 375 MB.
        val sourceBytes = 375_000_000L
        val reencoded = VideoCompressionPolicy.estimateSentBytes(
            sourceBytes = sourceBytes,
            sourceDurationMillis = 60_000,
            shortSide = 2160,
            durationMillis = 10_000,
            quality = MediaQuality.Standard,
            muted = true,
        )
        assertEquals(MessageLimits.VIDEO_STANDARD_BITRATE.toLong() * 10 / 8, reencoded)

        val copied = VideoCompressionPolicy.estimateSentBytes(
            sourceBytes = 2_500_000,
            sourceDurationMillis = 10_000,
            shortSide = 480,
            durationMillis = 5_000,
            quality = MediaQuality.High,
            muted = false,
        )
        // Half the file plus 5 s of AAC.
        assertEquals(1_250_000 + 128_000L * 5 / 8, copied)
    }
}
