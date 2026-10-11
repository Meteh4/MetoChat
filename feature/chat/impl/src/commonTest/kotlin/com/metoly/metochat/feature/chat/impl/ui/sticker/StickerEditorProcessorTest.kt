package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.ui.geometry.Offset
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
            polygon = listOf(Offset(1f, 1f), Offset(6f, 1f), Offset(6f, 6f), Offset(1f, 6f)),
        )

        assertTrue((cutout[3 * 8 + 3].toInt() and 0xFF) > 0)
        assertEquals(0, cutout[0].toInt() and 0xFF)
        assertEquals(0, cutout[7 * 8 + 7].toInt() and 0xFF)
        assertTrue(cutout.any { (it.toInt() and 0xFF) in 1..254 })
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
}
