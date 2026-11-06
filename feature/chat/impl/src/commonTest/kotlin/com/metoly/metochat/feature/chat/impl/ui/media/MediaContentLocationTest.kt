@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MediaContentLocationTest {

    private val page = Size(1080f, 1920f)

    private fun locationRect(content: Size?, sideways: Boolean = false): Rect =
        mediaContentLocation(content, sideways).location(page, LayoutDirection.Ltr)

    @Test
    fun `a known size gives its fit box, centred`() {
        // A 4:3 photo in a tall page fits by width.
        val rect = locationRect(Size(4000f, 3000f))

        assertEquals(1080f, rect.width)
        assertEquals(810f, rect.height)
        assertEquals(Offset(0f, (1920f - 810f) / 2f), rect.topLeft)
    }

    @Test
    fun `a sideways size gives the rotated fit box`() {
        // The same photo turned a quarter turn is taller than it was wide.
        val rect = locationRect(Size(4000f, 3000f), sideways = true)

        assertEquals(1080f, rect.width)
        assertEquals(1440f, rect.height)
        assertEquals(Offset(0f, (1920f - 1440f) / 2f), rect.topLeft)
    }

    @Test
    fun `an unknown size is the square the page draws, never an empty rectangle`() {
        // Telephoto hides the content behind a zero scale for an unspecified location or an empty
        // rectangle: this is the photo whose size the app does not know, the one that opened black.
        val rect = locationRect(content = null)

        assertEquals(1080f, rect.width)
        assertEquals(1080f, rect.height)
        assertEquals(Offset(0f, (1920f - 1080f) / 2f), rect.topLeft)
        assertTrue(!rect.isEmpty)
    }

    @Test
    fun `zero, negative and unusable sizes fall back to the same square`() {
        val expected = locationRect(content = null)

        assertEquals(expected, locationRect(Size.Zero))
        assertEquals(expected, locationRect(Size(0f, 3000f)))
        assertEquals(expected, locationRect(Size(-1f, 3000f)))
        assertEquals(expected, locationRect(Size(Float.NaN, Float.POSITIVE_INFINITY)))
    }

    @Test
    fun `a portrait size fits by height in a wide page`() {
        val wide = Size(1920f, 1080f)
        val rect = mediaContentLocation(Size(3000f, 4000f), sideways = false).location(wide, LayoutDirection.Ltr)

        assertEquals(810f, rect.width)
        assertEquals(1080f, rect.height)
        assertEquals(Offset((1920f - 810f) / 2f, 0f), rect.topLeft)
    }

    @Test
    fun `the bounds always follow the drawn box, whatever the media`() {
        // The invariant the viewer relies on: the zoom bounds and the shared element's resting
        // rectangle are the rectangle the page paints, and neither is ever empty.
        val contents = listOf(null, Size.Zero, Size(4000f, 3000f), Size(3000f, 4000f), Size(1f, 1f))
        val pages = listOf(Size(1080f, 1920f), Size(1920f, 1080f), Size(800f, 800f))
        for (content in contents) {
            for (size in pages) {
                for (sideways in listOf(false, true)) {
                    val rect = mediaContentLocation(content, sideways).location(size, LayoutDirection.Ltr)
                    val fitted = fittedPhotoSize(
                        size,
                        content?.let { if (sideways && it.isUsable()) Size(it.height, it.width) else it },
                    )

                    assertEquals(fitted.width, rect.width, "width for $content in $size (sideways=$sideways)")
                    assertEquals(fitted.height, rect.height, "height for $content in $size (sideways=$sideways)")
                    assertTrue(!rect.isEmpty, "empty rectangle for $content in $size (sideways=$sideways)")
                }
            }
        }
    }
}
