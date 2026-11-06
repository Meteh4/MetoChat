package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals

class ZoomablePhotoSizeTest {
    @Test
    fun portraitPhotoSharesItsVisibleFitBoundsNotTheFullViewport() {
        assertEquals(Size(200f, 400f), fittedPhotoSize(Size(800f, 400f), Size(100f, 200f)))
    }

    @Test
    fun landscapeAndSquarePhotosKeepTheirOwnAspectRatios() {
        assertEquals(Size(800f, 400f), fittedPhotoSize(Size(800f, 600f), Size(200f, 100f)))
        assertEquals(Size(600f, 600f), fittedPhotoSize(Size(800f, 600f), Size(100f, 100f)))
        assertEquals(Size(400f, 50f), fittedPhotoSize(Size(400f, 800f), Size(4000f, 500f)))
    }

    @Test
    fun missingDimensionsUseACenteredSquareInsteadOfAFullscreenFlash() {
        assertEquals(Size(400f, 400f), fittedPhotoSize(Size(400f, 800f), null))
        assertEquals(Size(400f, 400f), fittedPhotoSize(Size(400f, 800f), Size.Unspecified))
        assertEquals(Size(400f, 400f), fittedPhotoSize(Size(400f, 800f), Size(0f, 250f)))
    }

    @Test
    fun anEmptyViewportCannotProduceImageBounds() {
        assertEquals(Size.Zero, fittedPhotoSize(Size.Zero, Size(200f, 100f)))
        assertEquals(Size.Zero, fittedPhotoSize(Size(Float.POSITIVE_INFINITY, 400f), null))
    }

    @Test
    fun theSharpDecodeIsSizedForTheScreenAndSnappedToACacheStep() {
        // Twice the 900-px edge the page can show, rounded up to the next 64 px.
        assertEquals(1856, viewerDecodeEdge(900f))
        // A photo never decodes under the floor, however small the window.
        assertEquals(640, viewerDecodeEdge(100f))
    }

    @Test
    fun theSharpDecodeNeverPassesTheMessageMaximum() {
        // The message caps a photo at 2048 px (ADR 0063); a taller window would ask for more.
        assertEquals(2048, viewerDecodeEdge(1200f))
        assertEquals(2048, viewerDecodeEdge(4000f))
    }

    @Test
    fun anUnknownViewportFallsBackToTheFloor() {
        assertEquals(640, viewerDecodeEdge(0f))
        assertEquals(640, viewerDecodeEdge(Float.NaN))
        assertEquals(640, viewerDecodeEdge(Float.POSITIVE_INFINITY))
    }
}
