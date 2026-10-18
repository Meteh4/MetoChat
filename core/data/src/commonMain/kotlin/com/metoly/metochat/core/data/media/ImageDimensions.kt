@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlinx.serialization.Serializable

/** Pixel size of an image. */
@Serializable
internal data class ImageSize(val width: Int, val height: Int)

/**
 * Reads the pixel size from the header of a JPEG, PNG, GIF or WebP file without decoding it.
 * Returns `null` for other formats or a damaged header. JPEG sizes are as stored (the EXIF
 * orientation is not applied), which is right for files written by [ImageCompressor].
 */
internal object ImageDimensions {

    fun read(bytes: ByteArray): ImageSize? = when {
        bytes.startsWith(PNG_SIGNATURE) -> png(bytes)
        bytes.startsWith(GIF87) || bytes.startsWith(GIF89) -> gif(bytes)
        bytes.size > 2 && bytes.u8(0) == 0xFF && bytes.u8(1) == 0xD8 -> jpeg(bytes)
        bytes.startsWith(RIFF) && bytes.startsWith(WEBP, offset = 8) -> webp(bytes)
        else -> null
    }?.takeIf { it.width > 0 && it.height > 0 }

    private fun png(bytes: ByteArray): ImageSize? {
        // Signature (8) + IHDR length (4) + "IHDR" (4), then width and height (big endian).
        if (bytes.size < 24) return null
        return ImageSize(bytes.u32be(16), bytes.u32be(20))
    }

    private fun gif(bytes: ByteArray): ImageSize? {
        if (bytes.size < 10) return null
        return ImageSize(bytes.u16le(6), bytes.u16le(8))
    }

    private fun jpeg(bytes: ByteArray): ImageSize? {
        var offset = 2
        while (offset + 9 < bytes.size) {
            if (bytes.u8(offset) != 0xFF) return null
            val marker = bytes.u8(offset + 1)
            when {
                marker == 0xFF -> offset++ // Fill byte.
                marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7 -> offset += 2 // No length.
                marker in SOF_MARKERS -> return ImageSize(width = bytes.u16be(offset + 7), height = bytes.u16be(offset + 5))
                else -> offset += 2 + bytes.u16be(offset + 2)
            }
        }
        return null
    }

    private fun webp(bytes: ByteArray): ImageSize? {
        if (bytes.size < 30) return null
        return when {
            bytes.startsWith(VP8X, offset = 12) -> ImageSize(1 + bytes.u24le(24), 1 + bytes.u24le(27))
            bytes.startsWith(VP8L, offset = 12) -> {
                // 14 bits width - 1, 14 bits height - 1, after the 0x2F signature byte.
                val bits = bytes.u8(21) or (bytes.u8(22) shl 8) or (bytes.u8(23) shl 16) or (bytes.u8(24) shl 24)
                ImageSize(1 + (bits and 0x3FFF), 1 + ((bits shr 14) and 0x3FFF))
            }
            bytes.startsWith(VP8, offset = 12) -> ImageSize(bytes.u16le(26) and 0x3FFF, bytes.u16le(28) and 0x3FFF)
            else -> null
        }
    }

    private fun ByteArray.startsWith(prefix: ByteArray, offset: Int = 0): Boolean =
        size >= offset + prefix.size && prefix.indices.all { this[offset + it] == prefix[it] }

    private fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xFF

    private fun ByteArray.u16be(index: Int): Int = (u8(index) shl 8) or u8(index + 1)

    private fun ByteArray.u16le(index: Int): Int = u8(index) or (u8(index + 1) shl 8)

    private fun ByteArray.u24le(index: Int): Int = u8(index) or (u8(index + 1) shl 8) or (u8(index + 2) shl 16)

    private fun ByteArray.u32be(index: Int): Int =
        (u8(index) shl 24) or (u8(index + 1) shl 16) or (u8(index + 2) shl 8) or u8(index + 3)

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val GIF87 = "GIF87a".encodeToByteArray()
    private val GIF89 = "GIF89a".encodeToByteArray()
    private val RIFF = "RIFF".encodeToByteArray()
    private val WEBP = "WEBP".encodeToByteArray()
    private val VP8 = "VP8 ".encodeToByteArray()
    private val VP8L = "VP8L".encodeToByteArray()
    private val VP8X = "VP8X".encodeToByteArray()

    /** Start-of-frame markers (baseline, progressive, lossless, ...); not DHT (C4), JPG (C8), DAC (CC). */
    private val SOF_MARKERS = setOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF)
}
