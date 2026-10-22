@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the media editor says about a video's size before it is sent (ADR 0043): the fact that a
 * video leaves the device exactly as it was picked, and the warning when what would be uploaded is
 * larger than a message may carry.
 */
class VideoSendNoticeTest {

    @Test
    fun aPhotoHasNothingToSayAboutVideoSizes() {
        val photo = staged(kind = AttachmentKind.Image, sizeBytes = 2_000)

        assertNull(videoSendNotice(photo, preview = null, canCompressVideos = false))
    }

    @Test
    fun aVideoThatFitsOnADeviceWithoutAVideoEncoderIsSentAsPicked() {
        val video = staged(sizeBytes = 8L * MEBIBYTE)

        val notice = videoSendNotice(video, preview = null, canCompressVideos = false)

        assertEquals(VideoSendState.AsPicked, notice?.state)
        assertEquals(8L * MEBIBYTE, notice?.sizeBytes)
        assertFalse(notice?.isWarning == true)
    }

    @Test
    fun aVideoOverTheLimitOnADeviceWithoutAVideoEncoderIsAWarning() {
        val video = staged(sizeBytes = 120L * MEBIBYTE)

        val notice = videoSendNotice(video, preview = null, canCompressVideos = false)

        assertEquals(VideoSendState.AsPickedTooLarge, notice?.state)
        assertEquals(120L * MEBIBYTE, notice?.sizeBytes)
        assertEquals(MessageLimits.MAX_FILE_BYTES, notice?.maxBytes)
        assertTrue(notice?.isWarning == true)
    }

    @Test
    fun aReducedVideoThatFitsAfterwardsSaysNothing() {
        val video = staged(sizeBytes = 20L * MEBIBYTE)

        val notice = videoSendNotice(video, preview = previewOf(durationMillis = 10_000), canCompressVideos = true)

        assertNull(notice)
    }

    @Test
    fun aVideoThatIsStillTooLargeAfterReducingIsAWarning() {
        // A two-hour video at the standard level comes out well over one message's file.
        val video = staged(sizeBytes = 400L * MEBIBYTE)

        val notice = videoSendNotice(video, preview = previewOf(durationMillis = 2 * 60 * 60 * 1_000), canCompressVideos = true)

        assertEquals(VideoSendState.TooLarge, notice?.state)
        assertTrue(notice?.isWarning == true)
        assertTrue((notice?.sizeBytes ?: 0L) > MessageLimits.MAX_FILE_BYTES)
    }

    @Test
    fun aDeviceThatCannotReduceVideosFallsBackToThePickedSize() {
        val video = staged(sizeBytes = 60L * MEBIBYTE)

        val notice = videoSendNotice(video, preview = null, canCompressVideos = true)

        assertEquals(VideoSendState.TooLarge, notice?.state)
        assertEquals(60L * MEBIBYTE, notice?.sizeBytes)
    }

    @Test
    fun nothingIsSaidWhileTheVideoIsStillBeingRead() {
        // A 60 MB clip is over the limit as a file, but its read may well show it fits: a warning
        // raised on the picked size would be withdrawn a second later.
        val video = staged(sizeBytes = 60L * MEBIBYTE)
        val reading = VideoPreviewUi(key = "/picked/file", isLoading = true)

        assertNull(videoSendNotice(video, preview = reading, canCompressVideos = true))
        // Where the device cannot reduce videos the picked size is the truth already.
        assertEquals(VideoSendState.AsPickedTooLarge, videoSendNotice(video, reading, canCompressVideos = false)?.state)
    }

    @Test
    fun anHdrVideoIsNotPromisedAReductionItWillNotGet() {
        // The tools copy an HDR picture as recorded, so the estimate stays at the source's rate.
        val video = staged(sizeBytes = 400L * MEBIBYTE)
        val hdr = previewOf(durationMillis = 10_000).copy(isHdr = true)

        val notice = videoSendNotice(video, hdr, canCompressVideos = true)

        assertEquals(VideoSendState.TooLarge, notice?.state)
        assertTrue((notice?.sizeBytes ?: 0L) > MessageLimits.MAX_FILE_BYTES)
    }

    private fun staged(
        kind: AttachmentKind = AttachmentKind.Video,
        sizeBytes: Long,
    ): StagedAttachmentUi = StagedAttachmentUi(
        file = LocalFile(
            uri = "/picked/file",
            name = if (kind == AttachmentKind.Video) "clip.mp4" else "photo.jpg",
            sizeBytes = sizeBytes,
            mimeType = if (kind == AttachmentKind.Video) "video/mp4" else "image/jpeg",
        ),
        kind = kind,
    )

    /** A video read by a real toolkit: 1920×1080, so standard quality reduces it. */
    private fun previewOf(durationMillis: Long): VideoPreviewUi = VideoPreviewUi(
        key = "/picked/file",
        durationMillis = durationMillis,
        width = 1920,
        height = 1080,
    )

    private companion object {
        const val MEBIBYTE = 1024L * 1024L
    }
}
