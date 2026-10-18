@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.sticker.StickerFormats
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteAnimation
import io.github.yuroyami.imagekodec.KiteBitmap
import io.github.yuroyami.imagekodec.KiteFrame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class StickerAnimationNormalizerTest {

    private val normalizer = StickerAnimationNormalizer()

    @Test
    fun stillImageIsKeptByteForByte() = runTest {
        val png = ImageKodec.encodePng(solidBitmap(64, 48, 0xFF2266AA.toInt()))

        val result = normalizer.normalize(png, StickerFormats.PNG)

        val sticker = assertIs<AppResult.Success<NormalizedSticker>>(result).data
        assertEquals(StickerFormats.PNG, sticker.mimeType)
        assertContentEquals(png, sticker.bytes)
    }

    @Test
    fun smallAnimationWithinBudgetIsKeptByteForByte() = runTest {
        val gif = ImageKodec.encodeGif(animation(frames = 4, width = 32, height = 32))

        val result = normalizer.normalize(gif, StickerFormats.GIF)

        val sticker = assertIs<AppResult.Success<NormalizedSticker>>(result).data
        assertEquals(StickerFormats.GIF, sticker.mimeType)
        assertContentEquals(gif, sticker.bytes)
    }

    @Test
    fun longAnimationIsThinnedToTheFrameBudgetAsGif() = runTest {
        val frames = StickerFormats.MAX_ANIMATION_FRAMES + 30
        val gif = ImageKodec.encodeGif(animation(frames = frames, width = 16, height = 16))

        val result = normalizer.normalize(gif, StickerFormats.GIF)

        val sticker = assertIs<AppResult.Success<NormalizedSticker>>(result).data
        assertEquals(StickerFormats.GIF, sticker.mimeType)
        val info = ImageKodec.probe(sticker.bytes)
        assertEquals(StickerFormats.MAX_ANIMATION_FRAMES, info.frameCount)
        assertEquals(16, info.width)
    }

    @Test
    fun oversizedFramesAreScaledToTheStickerSide() = runTest {
        val gif = ImageKodec.encodeGif(animation(frames = 2, width = 700, height = 350))

        val result = normalizer.normalize(gif, StickerFormats.GIF)

        val sticker = assertIs<AppResult.Success<NormalizedSticker>>(result).data
        val info = ImageKodec.probe(sticker.bytes)
        assertEquals(StickerFormats.MAX_DIMENSION, info.width)
        assertEquals(StickerFormats.MAX_DIMENSION / 2, info.height)
        assertEquals(2, info.frameCount)
    }

    @Test
    fun unreadableBytesAreRefusedAsUnsupported() = runTest {
        val result = normalizer.normalize(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), StickerFormats.GIF)

        assertEquals(AppResult.Failure(StickerLibraryError.UnsupportedFile), result)
    }

    @Test
    fun thinningKeepsDurationAndSpreadsKeptFramesEvenly() {
        val source = animation(frames = 10, width = 4, height = 4, delayMillis = 50)

        val thinned = thinFrames(source, maxFrames = 4)

        assertEquals(4, thinned.frames.size)
        assertEquals(source.durationMillis, thinned.durationMillis)
        assertEquals(listOf(100, 150, 100, 150), thinned.frames.map { it.delayMillis })
    }

    @Test
    fun thinningLeavesShortAnimationsAlone() {
        val source = animation(frames = 3, width = 4, height = 4)

        assertTrue(thinFrames(source, maxFrames = 3) === source)
    }

    @Test
    fun fittedSizeNeverUpscalesAndKeepsAspect() {
        assertEquals(100 to 50, fitWithinSide(100, 50, 512))
        assertEquals(512 to 256, fitWithinSide(1024, 512, 512))
        assertEquals(256 to 512, fitWithinSide(300, 600, 512))
    }

    private fun animation(frames: Int, width: Int, height: Int, delayMillis: Int = 80): KiteAnimation =
        KiteAnimation(
            width = width,
            height = height,
            frames = List(frames) { index ->
                val shade = (index * 37) and 0xFF
                KiteFrame(
                    bitmap = solidBitmap(width, height, (0xFF shl 24) or (shade shl 16) or (0x80 shl 8) or 0x40),
                    delayMillis = delayMillis,
                    delayRawCentiseconds = delayMillis / 10,
                )
            },
            loopCount = 0,
        )

    private fun solidBitmap(width: Int, height: Int, argb: Int): KiteBitmap =
        KiteBitmap(width, height, IntArray(width * height) { argb })
}
