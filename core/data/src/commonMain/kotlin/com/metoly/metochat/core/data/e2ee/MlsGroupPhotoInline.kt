@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.domain.group.MAX_GROUP_PHOTO_SOURCE_BYTES
import io.github.yuroyami.imagekodec.ImageKodec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** A group avatar is a small, static PNG INSIDE the bound MLS application ciphertext. There is
 * no Storage object, public URL, Room photo path or separate attachment key to leak. A received
 * event is checked before its bytes may become an in-memory Coil data URI. The data URI must be
 * displayed with Coil disk (and memory) caching disabled. */
@OptIn(ExperimentalEncodingApi::class)
internal object MlsGroupPhotoInline {
    const val MAX_PICKED_BYTES: Long = MAX_GROUP_PHOTO_SOURCE_BYTES
    const val MAX_PNG_BYTES: Int = 40_000
    private const val SIDE = 96
    private const val MAX_INPUT_DIMENSION = 30_000
    private const val MAX_INPUT_PIXELS = 16_000_000L
    private const val URI_PREFIX = "data:image/png;base64,"
    private val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    /** Strip source metadata and orientation while shrinking the picked image to an avatar, not
     * a full-size file in an MLS payload. Invalid, animated or oversized files fail closed. */
    fun normalize(picked: ByteArray): String? {
        if (picked.size.toLong() !in 1..MAX_PICKED_BYTES) return null
        val info = runCatching { ImageKodec.probe(picked) }.getOrNull() ?: return null
        if (!info.isDecodable || info.frameCount != 1 ||
            info.width !in 1..MAX_INPUT_DIMENSION || info.height !in 1..MAX_INPUT_DIMENSION ||
            info.width.toLong() * info.height > MAX_INPUT_PIXELS
        ) return null
        val image = runCatching {
            ImageKodec.decodeScaled(picked, SIDE, SIDE, applyOrientation = true)
        }.getOrNull() ?: return null
        if (image.width !in 1..SIDE || image.height !in 1..SIDE) return null
        val png = runCatching { ImageKodec.encodePng(image) }.getOrNull() ?: return null
        return try {
            if (!validPng(png)) null else Base64.Default.encode(png)
        } finally {
            png.fill(0)
        }
    }

    /** Null is an authenticated removal, not a missing or malformed upload. */
    fun valid(pngBase64: String?): Boolean = pngBase64 == null || validEncoded(pngBase64)

    fun dataUri(pngBase64: String?): String? = pngBase64?.takeIf { validEncoded(it) }?.let { URI_PREFIX + it }

    private fun validEncoded(value: String): Boolean {
        if (value.isEmpty() || value.length > (MAX_PNG_BYTES + 2) / 3 * 4) return false
        val bytes = runCatching { Base64.Default.decode(value) }.getOrNull() ?: return false
        return try {
            validPng(bytes) && Base64.Default.encode(bytes) == value
        } finally {
            bytes.fill(0)
        }
    }

    private fun validPng(bytes: ByteArray): Boolean {
        if (bytes.size !in 57..MAX_PNG_BYTES ||
            !pngSignature.indices.all { bytes[it] == pngSignature[it] }
        ) return false
        fun word(offset: Int): Int = ((bytes[offset].toInt() and 0xff) shl 24) or
            ((bytes[offset + 1].toInt() and 0xff) shl 16) or
            ((bytes[offset + 2].toInt() and 0xff) shl 8) or
            (bytes[offset + 3].toInt() and 0xff)
        var offset = 8
        var hasImageData = false
        while (offset <= bytes.size - 12) {
            val length = word(offset)
            if (length < 0 || length > bytes.size - offset - 12) return false
            val type = word(offset + 4)
            if (offset == 8 && (type != 0x49484452 || length != 13 ||
                    word(offset + 8) !in 1..SIDE || word(offset + 12) !in 1..SIDE)
            ) return false
            if (type == 0x49484452 && offset != 8 ||
                // APNG extensions must never sneak additional animation frames into a static avatar.
                type == 0x6163544c || type == 0x6663544c || type == 0x66644154
            ) return false
            if (type == 0x49444154 && length > 0) hasImageData = true
            // Validate the entire chunk stream, not just the IHDR prefix: no forged 1px header,
            // truncated data, unchecked metadata or trailing bytes reach the image decoder.
            var crc = -1
            for (i in offset + 4 until offset + 8 + length) {
                crc = crc xor (bytes[i].toInt() and 0xff)
                repeat(8) { crc = (crc ushr 1) xor if (crc and 1 == 1) 0xEDB88320.toInt() else 0 }
            }
            if (crc.inv() != word(offset + 8 + length)) return false
            offset += length + 12
            if (type == 0x49454e44) {
                if (!hasImageData || length != 0 || offset != bytes.size) return false
                val info = runCatching { ImageKodec.probe(bytes) }.getOrNull() ?: return false
                return info.isDecodable && info.frameCount == 1 &&
                    info.width in 1..SIDE && info.height in 1..SIDE &&
                    info.width == word(16) && info.height == word(20)
            }
        }
        return false
    }
}
