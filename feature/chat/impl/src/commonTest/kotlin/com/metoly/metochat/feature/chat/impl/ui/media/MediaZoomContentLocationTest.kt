@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MediaZoomContentLocationTest {
    private val viewport = Size(1170f, 2532f)

    @Test
    fun alreadyFittedVideosDoNotGetASecondInitialScale() {
        val sources = listOf(
            Size(360f, 640f),   // portrait smaller than the screen
            Size(1080f, 1920f), // portrait just below the screen resolution
            Size(1920f, 1080f), // landscape
            Size(100f, 100f),   // square
            Size(2160f, 3840f), // portrait larger than the screen
        )
        for (source in sources) {
            val bounds = mediaContentLocation(source, contentAlreadyFitted = true)
                .location(viewport, LayoutDirection.Ltr)
            // The canvas has already fitted these pixels to the viewport. Telephoto's own Fit
            // must therefore calculate a neutral base scale rather than enlarging them again.
            val baseScale = ContentScale.Fit.computeScaleFactor(bounds.size, viewport)
            assertEquals(1f, baseScale.scaleX, 0.001f, "source=$source")
            assertEquals(1f, baseScale.scaleY, 0.001f, "source=$source")
            assertTrue(bounds.width <= viewport.width + 0.01f)
            assertTrue(bounds.height <= viewport.height + 0.01f)
        }
    }

    @Test
    fun insideLocationWouldMagnifyAnAlreadyFittedSmallVideo() {
        val bounds = mediaContentLocation(Size(360f, 640f), contentAlreadyFitted = false)
            .location(viewport, LayoutDirection.Ltr)
        assertTrue(ContentScale.Fit.computeScaleFactor(bounds.size, viewport).scaleX > 3f)
    }

    @Test
    fun missingDimensionsMatchThePhotosCenteredSquareFallback() {
        for (viewport in listOf(Size(400f, 800f), Size(800f, 400f))) {
            val bounds = mediaContentLocation(null, contentAlreadyFitted = true).location(viewport, LayoutDirection.Ltr)
            assertEquals(fittedPhotoSize(viewport, null), bounds.size)
            assertEquals((viewport.width - bounds.width) / 2, bounds.left, 0.5f)
            assertEquals((viewport.height - bounds.height) / 2, bounds.top, 0.5f)
            assertEquals(1f, ContentScale.Fit.computeScaleFactor(bounds.size, viewport).scaleX, 0.001f)
        }
    }
}
