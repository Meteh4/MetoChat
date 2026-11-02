@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteAnimation
import io.github.yuroyami.imagekodec.KiteBitmap
import io.github.yuroyami.imagekodec.KiteFrame
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** These test the bounded inline payload, not a Storage upload or a mock encryption scheme. */
@OptIn(ExperimentalEncodingApi::class)
internal class MlsGroupPhotoInlineTest {
    @Test
    fun stillPhotoIsDownscaledAndReencodedAsAStaticBoundedPng() {
        val picked = ImageKodec.encodePng(KiteBitmap(240, 120, IntArray(240 * 120) { 0xFF2666AA.toInt() }))
        val normalized = assertNotNull(MlsGroupPhotoInline.normalize(picked))
        assertTrue(MlsGroupPhotoInline.valid(normalized))
        val png = Base64.Default.decode(normalized)
        val info = ImageKodec.probe(png)
        assertTrue(info.isDecodable)
        assertEquals(1, info.frameCount)
        assertTrue(info.width in 1..96 && info.height in 1..96)
        assertTrue(png.size <= MlsGroupPhotoInline.MAX_PNG_BYTES)
        assertEquals("data:image/png;base64,$normalized", MlsGroupPhotoInline.dataUri(normalized))
    }

    @Test
    fun explicitRemovalIsValidButMalformedAndNonCanonicalImagesAreNot() {
        assertTrue(MlsGroupPhotoInline.valid(null))
        assertNull(MlsGroupPhotoInline.dataUri(null))
        assertFalse(MlsGroupPhotoInline.valid(""))
        assertFalse(MlsGroupPhotoInline.valid("not base64!"))
        assertFalse(MlsGroupPhotoInline.valid(Base64.Default.encode(ByteArray(36))))
        assertFalse(MlsGroupPhotoInline.valid("A".repeat(60_000)))
        val real = ImageKodec.encodePng(KiteBitmap(2, 2, IntArray(4) { 0xFF123456.toInt() }))
        val altered = real.copyOf().also { it[19] = 97 } // 2px becomes 97px: out of bounds.
        assertFalse(MlsGroupPhotoInline.valid(Base64.Default.encode(altered)))
        assertNull(MlsGroupPhotoInline.dataUri(Base64.Default.encode(altered)))
        assertFalse(MlsGroupPhotoInline.valid(Base64.Default.encode(real) + "="))
        val corruptCrc = real.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertFalse(MlsGroupPhotoInline.valid(Base64.Default.encode(corruptCrc)))
    }

    @Test
    fun forgedPngHeaderWithoutImageDataOrEndChunkIsNotAGroupPhoto() {
        val fake = ByteArray(80)
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(fake)
        fake[11] = 13
        byteArrayOf(0x49, 0x48, 0x44, 0x52).copyInto(fake, destinationOffset = 12)
        fake[19] = 1
        fake[23] = 1
        assertFalse(MlsGroupPhotoInline.valid(Base64.Default.encode(fake)))
    }

    @Test
    fun animatedOrUnreadableSourceCannotBeSentAsAGroupPhoto() {
        val frame = KiteBitmap(2, 2, IntArray(4) { 0xFF00CC88.toInt() })
        val gif = ImageKodec.encodeGif(KiteAnimation(2, 2, listOf(
            KiteFrame(frame, delayMillis = 80, delayRawCentiseconds = 8),
            KiteFrame(frame, delayMillis = 80, delayRawCentiseconds = 8),
        ), loopCount = 0))
        assertNull(MlsGroupPhotoInline.normalize(gif))
        assertNull(MlsGroupPhotoInline.normalize(byteArrayOf(1, 2, 3, 4)))
        assertNull(MlsGroupPhotoInline.normalize(ByteArray(0)))
    }
}
