@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoFrameTransformTest {
    private val source = Size(1920f, 1080f)
    private val portraitViewport = Size(1080f, 1920f)

    private fun assertPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 0.01f)
        assertEquals(expected.y, actual.y, 0.01f)
    }

    @Test
    fun portraitTrackFillsPortraitViewportAndRotatesCorners() {
        val transform = VideoFrameTransform(0f, 1f, -1f, 0f)
        assertEquals(Size(1080f, 1920f), transform.displaySize(source))
        val matrix = transform.fittedMatrix(source, portraitViewport, ContentScale.Fit)
        assertPoint(Offset(1080f, 0f), matrix.map(Offset.Zero))
        assertPoint(Offset(1080f, 1920f), matrix.map(Offset(1920f, 0f)))
        assertPoint(Offset.Zero, matrix.map(Offset(0f, 1080f)))
    }

    @Test
    fun landscapeIsCenteredWithBlackLetterboxingRatherThanDistorted() {
        val transform = VideoFrameTransform.Identity
        val matrix = transform.fittedMatrix(source, portraitViewport, ContentScale.Fit)
        assertPoint(Offset(0f, 656.25f), matrix.map(Offset.Zero))
        assertPoint(Offset(1080f, 1263.75f), matrix.map(Offset(1920f, 1080f)))
    }

    @Test
    fun upsideDownAndOtherPortraitDirectionKeepAllCornersInBounds() {
        val upsideDown = VideoFrameTransform(-1f, 0f, 0f, -1f)
            .fittedMatrix(source, source, ContentScale.Fit)
        assertPoint(Offset(1920f, 1080f), upsideDown.map(Offset.Zero))
        assertPoint(Offset.Zero, upsideDown.map(Offset(1920f, 1080f)))
        val otherPortrait = VideoFrameTransform(0f, -1f, 1f, 0f)
            .fittedMatrix(source, portraitViewport, ContentScale.Fit)
        assertPoint(Offset(0f, 1920f), otherPortrait.map(Offset.Zero))
        assertPoint(Offset(1080f, 0f), otherPortrait.map(Offset(1920f, 1080f)))
    }

    @Test
    fun mirroredAndAlreadyOrientedPixelsAreNotMistakenForQuarterTurns() {
        val mirror = VideoFrameTransform(-1f, 0f, 0f, 1f)
        val matrix = mirror.fittedMatrix(source, source, ContentScale.Fit)
        assertPoint(Offset(1920f, 0f), matrix.map(Offset.Zero))
        assertPoint(Offset(0f, 1080f), matrix.map(Offset(1920f, 1080f)))
        val portraitPixels = Size(1080f, 1920f)
        assertEquals(portraitPixels, VideoFrameTransform.Identity.displaySize(portraitPixels))
    }

    @Test
    fun invalidTransformsFallBackToIdentity() {
        assertEquals(VideoFrameTransform.Identity, VideoFrameTransform.validOrIdentity(0f, 0f, 0f, 0f))
        assertEquals(VideoFrameTransform.Identity, VideoFrameTransform.validOrIdentity(Float.NaN, 0f, 0f, 1f))
    }
}
