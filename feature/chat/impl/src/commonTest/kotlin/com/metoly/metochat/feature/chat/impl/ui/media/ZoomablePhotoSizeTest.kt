package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
    fun invalidMetadataIsTreatedAsUnknownUntilTheImageIsDecoded() {
        assertNull(photoSizeFromMetadata(null, 100))
        assertNull(photoSizeFromMetadata(0, 100))
        assertNull(photoSizeFromMetadata(100, -1))
        assertEquals(Size(100f, 200f), photoSizeFromMetadata(100, 200))
    }

    @Test
    fun anEmptyViewportCannotProduceImageBounds() {
        assertEquals(Size.Zero, fittedPhotoSize(Size.Zero, Size(200f, 100f)))
        assertEquals(Size.Zero, fittedPhotoSize(Size(Float.POSITIVE_INFINITY, 400f), null))
    }
}
