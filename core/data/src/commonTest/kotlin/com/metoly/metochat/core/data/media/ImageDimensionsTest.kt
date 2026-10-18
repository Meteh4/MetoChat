@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImageDimensionsTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun pngSizeComesFromTheHeader() {
        val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) +
            bytes(0, 0, 0, 13) + "IHDR".encodeToByteArray() +
            bytes(0, 0, 0x07, 0x80, 0, 0, 0x04, 0x38)

        assertEquals(ImageSize(1920, 1080), ImageDimensions.read(png))
    }

    @Test
    fun gifSizeComesFromTheHeader() {
        val gif = "GIF89a".encodeToByteArray() + bytes(0x40, 0x01, 0xF0, 0x00)

        assertEquals(ImageSize(320, 240), ImageDimensions.read(gif))
    }

    @Test
    fun jpegSizeComesFromTheFrameHeaderAfterOtherSegments() {
        val jpeg = bytes(0xFF, 0xD8) +
            bytes(0xFF, 0xE0, 0x00, 0x04, 0x00, 0x00) + // APP0 with two payload bytes.
            bytes(0xFF, 0xC2, 0x00, 0x11, 0x08, 0x02, 0x58, 0x03, 0x20) + // Progressive: 600 high, 800 wide.
            ByteArray(12)

        assertEquals(ImageSize(800, 600), ImageDimensions.read(jpeg))
    }

    @Test
    fun webpExtendedSizeComesFromTheHeader() {
        val webp = "RIFF".encodeToByteArray() + bytes(0, 0, 0, 0) + "WEBP".encodeToByteArray() +
            "VP8X".encodeToByteArray() + ByteArray(8) +
            bytes(0x7F, 0x02, 0x00) + bytes(0xDF, 0x01, 0x00) // 640 - 1, 480 - 1.

        assertEquals(ImageSize(640, 480), ImageDimensions.read(webp))
    }

    @Test
    fun unknownOrDamagedFilesHaveNoSize() {
        assertNull(ImageDimensions.read(ByteArray(0)))
        assertNull(ImageDimensions.read("not an image".encodeToByteArray()))
        assertNull(ImageDimensions.read(bytes(0xFF, 0xD8, 0x00, 0x00)))
        assertNull(ImageDimensions.read("GIF89a".encodeToByteArray() + bytes(0, 0, 0, 0)))
    }
}
