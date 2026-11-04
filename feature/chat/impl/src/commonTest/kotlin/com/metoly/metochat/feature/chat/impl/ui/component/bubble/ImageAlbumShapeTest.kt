package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.shape.RoundedCornerShape
import com.metoly.metochat.feature.chat.impl.ui.component.BubbleCornerRadius
import kotlin.test.Test
import kotlin.test.assertEquals

class ImageAlbumShapeTest {
    @Test
    fun aSinglePhotoKeepsAllTheBubblesCorners() {
        assertEquals(RoundedCornerShape(BubbleCornerRadius), albumTileShape(1, 0))
    }

    @Test
    fun twoPhotosRoundOnlyTheOuterEnds() {
        assertEquals(
            RoundedCornerShape(topStart = BubbleCornerRadius, bottomStart = BubbleCornerRadius),
            albumTileShape(2, 0),
        )
        assertEquals(
            RoundedCornerShape(topEnd = BubbleCornerRadius, bottomEnd = BubbleCornerRadius),
            albumTileShape(2, 1),
        )
    }

    @Test
    fun threePhotosKeepTheBigTilesTopAndTheLowerRowsBottomCorners() {
        assertEquals(
            RoundedCornerShape(topStart = BubbleCornerRadius, topEnd = BubbleCornerRadius),
            albumTileShape(3, 0),
        )
        assertEquals(RoundedCornerShape(bottomStart = BubbleCornerRadius), albumTileShape(3, 1))
        assertEquals(RoundedCornerShape(bottomEnd = BubbleCornerRadius), albumTileShape(3, 2))
    }

    @Test
    fun aGridRoundsItsFourOuterCornersEvenWithHiddenPhotos() {
        for (count in listOf(4, 7)) {
            assertEquals(RoundedCornerShape(topStart = BubbleCornerRadius), albumTileShape(count, 0))
            assertEquals(RoundedCornerShape(topEnd = BubbleCornerRadius), albumTileShape(count, 1))
            assertEquals(RoundedCornerShape(bottomStart = BubbleCornerRadius), albumTileShape(count, 2))
            assertEquals(RoundedCornerShape(bottomEnd = BubbleCornerRadius), albumTileShape(count, 3))
        }
    }
}
