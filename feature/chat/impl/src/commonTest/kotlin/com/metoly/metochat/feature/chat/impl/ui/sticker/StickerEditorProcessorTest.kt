@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.ui.geometry.Offset
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.StickerOrientation
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class StickerEditorProcessorTest {

    @Test
    fun lassoKeepsOnlyPixelsInsideItsClosedPolygon() {
        val mask = ByteArray(8 * 8) { 0xFF.toByte() }
        val cutout = applyStickerLasso(
            width = 8,
            height = 8,
            currentMask = mask,
            // Fractional edges cross the 4x4 subpixel samples, unlike integer-aligned edges.
            polygon = listOf(Offset(1.25f, 1.25f), Offset(6.25f, 1.25f), Offset(6.25f, 6.25f), Offset(1.25f, 6.25f)),
        )

        assertTrue((cutout[3 * 8 + 3].toInt() and 0xFF) > 0)
        assertEquals(0, cutout[0].toInt() and 0xFF)
        assertEquals(0, cutout[7 * 8 + 7].toInt() and 0xFF)
        assertTrue((cutout[3 * 8 + 1].toInt() and 0xFF) in 1..254)
    }

    @Test
    fun eraserCanBeUndoneByRestoringTheSameArea() {
        val fullMask = ByteArray(12 * 12) { 0xFF.toByte() }
        val center = listOf(Offset(6f, 6f))
        val erased = paintStickerMask(12, 12, fullMask, center, radius = 3f, restore = false)
        assertEquals(0, erased[6 * 12 + 6].toInt() and 0xFF)

        val restored = paintStickerMask(12, 12, erased, center, radius = 3f, restore = true)
        assertEquals(0xFF, restored[6 * 12 + 6].toInt() and 0xFF)
    }

    @Test
    fun exportIsA512PixelTransparentStickerWithAWhiteBorder() {
        val source = KiteBitmap(
            2,
            1,
            intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()),
        )
        val png = encodeEditedStickerPng(source, StickerCrop(), ByteArray(2) { 0xFF.toByte() })
        val decoded = ImageKodec.decode(png)

        assertEquals(512, decoded.width)
        assertEquals(512, decoded.height)
        assertEquals(0, decoded.argb[0] ushr 24)
        assertTrue((decoded.argb[256 * 512 + 256] ushr 24) > 0)
        val border = decoded.argb[256 * 512 + 31]
        assertTrue((border ushr 24) > 0)
        assertEquals(0xFFFFFF, border and 0xFFFFFF)
    }

    @Test
    fun exportCanLeaveTheWhiteBorderOut() {
        val source = KiteBitmap(2, 1, intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()))
        val png = encodeEditedStickerPng(source, StickerCrop(), ByteArray(2) { 0xFF.toByte() }, outline = false)
        val decoded = ImageKodec.decode(png)

        assertEquals(0, decoded.argb[256 * 512 + 31] ushr 24)
        assertTrue((decoded.argb[256 * 512 + 256] ushr 24) > 0)
    }

    @Test
    fun exportFitsTheVisibleSubjectInsteadOfTransparentSourceMargins() {
        val pixels = IntArray(100 * 100)
        for (y in 44 until 56) for (x in 45 until 55) pixels[y * 100 + x] = 0xFFFF0000.toInt()
        val source = KiteBitmap(100, 100, pixels)
        val mask = ByteArray(100 * 100) { 0xFF.toByte() }

        val rendered = renderEditedSticker(source, StickerCrop(), mask, StickerOrientation(), outline = false)
        var minX = rendered.width
        var minY = rendered.height
        var maxX = -1
        var maxY = -1
        for (y in 0 until rendered.height) for (x in 0 until rendered.width) {
            if ((rendered.argb[y * rendered.width + x] ushr 24) > 12) {
                minX = minOf(minX, x)
                minY = minOf(minY, y)
                maxX = maxOf(maxX, x)
                maxY = maxOf(maxY, y)
            }
        }

        assertTrue(maxX - minX + 1 >= 300)
        assertTrue(maxY - minY + 1 >= 360)
    }

    @Test
    fun exportBoundsRespectBothSourceAlphaAndTheEditedMask() {
        val pixels = IntArray(100 * 100)
        for (y in 44 until 56) {
            for (x in 10 until 20) pixels[y * 100 + x] = 0xFFFF0000.toInt()
            for (x in 70 until 90) pixels[y * 100 + x] = 0xFF00FF00.toInt()
        }
        val mask = ByteArray(100 * 100) { 0xFF.toByte() }
        for (y in 44 until 56) for (x in 70 until 90) mask[y * 100 + x] = 0

        val rendered = renderEditedSticker(
            KiteBitmap(100, 100, pixels), StickerCrop(), mask, StickerOrientation(), outline = false,
        )
        var minX = rendered.width
        var minY = rendered.height
        var maxX = -1
        var maxY = -1
        for (y in 0 until rendered.height) for (x in 0 until rendered.width) {
            if ((rendered.argb[y * rendered.width + x] ushr 24) > 12) {
                minX = minOf(minX, x)
                minY = minOf(minY, y)
                maxX = maxOf(maxX, x)
                maxY = maxOf(maxY, y)
            }
        }
        val visibleWidth = maxX - minX + 1
        val visibleHeight = maxY - minY + 1

        assertTrue(visibleHeight.toFloat() / visibleWidth > 0.7f)
    }

    @Test
    fun exportIsTurnedTheWayTheEditorShowedIt() {
        val source = KiteBitmap(2, 1, intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()))
        val turned = StickerOrientation(quarterTurns = 1)
        val mask = ByteArray(2) { 0xFF.toByte() }
        val rendered = renderEditedSticker(source, StickerCrop(), mask, turned, outline = false)

        // A clockwise quarter turn takes the left (red) end to the top and the right (green) end to the bottom.
        assertEquals(0xFF0000, rendered.argb[100 * 512 + 256] and 0xFFFFFF)
        assertEquals(0x00FF00, rendered.argb[412 * 512 + 256] and 0xFFFFFF)
        assertEquals(0, rendered.argb[256 * 512 + 40] ushr 24)
    }

    @Test
    fun cutoutMaskResamplesTheCutoutAlphaToTheSourceSize() {
        val opaque = 0xFF000000.toInt()
        val cutout = KiteBitmap(2, 2, intArrayOf(opaque, 0x00000000, 0x80000000.toInt(), opaque))

        val mask = cutoutMaskFor(cutout, 4, 4)

        assertEquals(16, mask.size)
        assertEquals(0xFF, mask[0].toInt() and 0xFF)
        assertEquals(0, mask[3].toInt() and 0xFF)
        assertEquals(0x80, mask[3 * 4].toInt() and 0xFF)
        assertEquals(0xFF, mask[3 * 4 + 3].toInt() and 0xFF)
    }
}
