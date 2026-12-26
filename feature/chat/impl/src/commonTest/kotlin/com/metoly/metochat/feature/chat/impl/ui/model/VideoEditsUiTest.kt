@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.collections.immutable.toImmutableList

class VideoEditsUiTest {

    @Test
    fun keptDurationFollowsTheTrimWithinTheVideo() {
        assertEquals(10_000, VideoEditsUi().keptDurationMillis(10_000))
        assertEquals(3_000, VideoEditsUi(trimStartMillis = 1_000, trimEndMillis = 4_000).keptDurationMillis(10_000))
        // An end past the video (it was read shorter later) counts to the video's end.
        assertEquals(9_000, VideoEditsUi(trimStartMillis = 1_000, trimEndMillis = 12_000).keptDurationMillis(10_000))
    }

    @Test
    fun identityIsNeitherTrimmedNorMuted() {
        assertTrue(VideoEditsUi().isIdentity)
        assertFalse(VideoEditsUi(muted = true).isIdentity)
        assertFalse(VideoEditsUi(trimStartMillis = 1).isIdentity)
        assertTrue(VideoEditsUi(trimEndMillis = 5_000).isTrimmed)
    }

    @Test
    fun previewPicksTheFrameNearestToAMoment() {
        val frames = List(4) { VideoFrameUi(byteArrayOf(it.toByte())) }
        val preview = VideoPreviewUi(key = "k", durationMillis = 8_000, frames = frames.toImmutableList())

        assertSame(frames[0], preview.frameAt(0))
        assertSame(frames[1], preview.frameAt(2_500))
        assertSame(frames[3], preview.frameAt(8_000))
        assertNull(VideoPreviewUi(key = "k", durationMillis = 8_000).frameAt(1_000))
    }
}
