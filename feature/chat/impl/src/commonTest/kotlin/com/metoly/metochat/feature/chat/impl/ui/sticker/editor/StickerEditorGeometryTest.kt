@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.metoly.metochat.feature.chat.impl.ui.sticker.StickerCrop
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class StickerEditorGeometryTest {

    private val allOrientations = (0..3).flatMap { turns ->
        listOf(StickerOrientation(turns, mirrored = false), StickerOrientation(turns, mirrored = true))
    }

    @Test
    fun everyOrientationMapsPointsThereAndBack() {
        val point = Offset(0.2f, 0.7f)
        allOrientations.forEach { orientation ->
            val back = orientation.toSource(orientation.fromSource(point))
            assertClose(point, back, "orientation $orientation")
        }
    }

    @Test
    fun aQuarterTurnShowsTheTopLeftCropAtTheTopRight() {
        val turned = StickerOrientation(quarterTurns = 1)
        val crop = StickerCrop(0f, 0f, 0.5f, 0.25f)

        val shown = turned.cropFromSource(crop)

        assertCropClose(StickerCrop(0.75f, 0f, 1f, 0.5f), shown)
        assertCropClose(crop, turned.cropToSource(shown))
    }

    @Test
    fun fourQuarterTurnsAndTwoMirrorsAreTheIdentity() {
        var orientation = StickerOrientation()
        repeat(4) { orientation = orientation.rotated() }
        orientation = orientation.mirroredHorizontally().mirroredHorizontally()
        assertTrue(orientation.isIdentity)
        assertEquals(200 to 100, StickerOrientation(quarterTurns = 1).orientedSize(100, 200))
    }

    @Test
    fun zoomingAroundAPointKeepsThatPointStill() {
        val canvas = Size(400f, 400f)
        val fitted = StickerViewport().imageRect(canvas, 200, 100)
        assertEquals(Rect(0f, 100f, 400f, 300f), fitted)

        val zoomed = StickerViewport().zoomedBy(2f, Offset(200f, 200f), canvas, 200, 100)

        assertEquals(2f, zoomed.zoom)
        assertEquals(Rect(-200f, 0f, 600f, 400f), zoomed.imageRect(canvas, 200, 100))
    }

    @Test
    fun zoomIsBoundedAndTheFittedViewIsTheRest() {
        val canvas = Size(400f, 400f)
        val far = StickerViewport().zoomedBy(100f, Offset(200f, 200f), canvas, 200, 100)
        assertEquals(StickerViewport.MAX_ZOOM, far.zoom)

        val close = far.zoomedBy(0.001f, Offset(200f, 200f), canvas, 200, 100)
        assertEquals(StickerViewport.MIN_ZOOM, close.zoom)
        assertTrue(close.isFitted)
    }

    @Test
    fun panningCannotPushTheImageEdgePastTheCanvasCentre() {
        val canvas = Size(400f, 400f)
        val zoomed = StickerViewport().zoomedBy(2f, Offset(200f, 200f), canvas, 200, 100)

        val pushed = zoomed.pannedBy(Offset(5_000f, 5_000f), canvas, 200, 100)

        val rect = pushed.imageRect(canvas, 200, 100)
        assertTrue(rect.left <= 200f)
        assertTrue(rect.top <= 200f)
    }

    @Test
    fun canvasPointsOutsideTheImageAreNullUnlessClamped() {
        val rect = Rect(0f, 100f, 400f, 300f)
        val identity = StickerOrientation()

        assertNull(canvasToSource(Offset(10f, 10f), rect, identity, 200, 100, clamp = false))
        val clamped = assertNotNull(canvasToSource(Offset(10f, 10f), rect, identity, 200, 100, clamp = true))
        assertEquals(0f, clamped.y)
        assertEquals(5f, clamped.x)
    }

    @Test
    fun canvasAndSourceMappingsAgreeUnderEveryOrientation() {
        val canvas = Size(400f, 400f)
        allOrientations.forEach { orientation ->
            val (shownWidth, shownHeight) = orientation.orientedSize(200, 100)
            val rect = StickerViewport().imageRect(canvas, shownWidth, shownHeight)
            val source = Offset(30f, 70f)
            val onCanvas = sourceToCanvas(source, rect, orientation, 200, 100)
            val back = assertNotNull(canvasToSource(onCanvas, rect, orientation, 200, 100, clamp = false))
            assertClose(source, back, "orientation $orientation")
        }
    }

    private fun assertClose(expected: Offset, actual: Offset, message: String) {
        assertTrue(
            abs(expected.x - actual.x) < 0.01f && abs(expected.y - actual.y) < 0.01f,
            "$message: expected $expected but was $actual",
        )
    }

    private fun assertCropClose(expected: StickerCrop, actual: StickerCrop) {
        assertTrue(
            abs(expected.left - actual.left) < 0.001f && abs(expected.top - actual.top) < 0.001f &&
                abs(expected.right - actual.right) < 0.001f && abs(expected.bottom - actual.bottom) < 0.001f,
            "expected $expected but was $actual",
        )
    }
}
