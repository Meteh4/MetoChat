@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.ui.geometry.Size
import io.github.kdroidfilter.composemediaplayer.PreviewableVideoPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoMetadata
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoCanvasTest {

    @Test
    fun `the aspect ratio and zoom bounds follow the video's metadata size`() {
        // The iOS player state's own aspectRatio never leaves the 16:9 default (ADR 0031):
        // the metadata's size is the only size every platform reports live.
        val state = PreviewableVideoPlayerState(metadata = VideoMetadata(width = 1080, height = 1920))
        assertEquals(1080f / 1920f, liveVideoAspectRatio(state))
        assertEquals(Size(1080f, 1920f), videoZoomContentSize(state))
    }

    @Test
    fun `the size the track shows beats the metadata's stored shape`() {
        // A phone's portrait video is stored landscape with a quarter turn on its track: the
        // metadata carries that stored shape, the platform's display size the shown one. The box
        // and the zoom bounds must follow the shown one, or the frame is drawn on its side.
        val state = PreviewableVideoPlayerState(metadata = VideoMetadata(width = 1920, height = 1080))
        val shown = Size(1080f, 1920f)
        assertEquals(1080f / 1920f, liveVideoAspectRatio(state, displaySize = shown))
        assertEquals(shown, videoZoomContentSize(state, displaySize = shown))
    }

    @Test
    fun `an unusable display size falls back to the metadata`() {
        val state = PreviewableVideoPlayerState(metadata = VideoMetadata(width = 1080, height = 1920))
        assertEquals(1080f / 1920f, liveVideoAspectRatio(state, displaySize = Size.Zero))
        assertEquals(Size(1080f, 1920f), videoZoomContentSize(state, displaySize = Size(0f, Float.NaN)))
    }

    @Test
    fun `a video of unknown size falls back to its aspect ratio for both`() {
        val state = PreviewableVideoPlayerState(aspectRatio = 4f / 3f)
        assertEquals(4f / 3f, liveVideoAspectRatio(state))
        // A 1080-line stand-in of the same shape: the zoom cap stays three times the on-screen size.
        assertEquals(Size(4f / 3f * 1080f, 1080f), videoZoomContentSize(state))
    }

    @Test
    fun `a nonsense aspect ratio falls back to 16_9`() {
        val state = PreviewableVideoPlayerState(aspectRatio = 0f)
        assertEquals(16f / 9f, liveVideoAspectRatio(state))
    }
}
