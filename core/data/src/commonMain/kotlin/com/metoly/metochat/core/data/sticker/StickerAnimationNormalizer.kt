@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.sticker.StickerFormats
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import io.github.yuroyami.imagekodec.ImageInfo
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteAnimation
import io.github.yuroyami.imagekodec.KiteFrame
import io.github.yuroyami.imagekodec.scaled
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A sticker file as it is kept: the bytes to store and the type they are. */
internal data class NormalizedSticker(val bytes: ByteArray, val mimeType: String) {
    override fun equals(other: Any?): Boolean =
        other is NormalizedSticker && mimeType == other.mimeType && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + mimeType.hashCode()
}

/**
 * Brings an imported sticker within the sticker budget ([StickerFormats]) so that every sticker in
 * the library plays everywhere it is shown. A still, or an animation already inside the budget,
 * is kept byte for byte (transparent WebP stays WebP). An animation beyond it — too many frames,
 * too large a frame, or too many pixels for a chat row to hold while it plays — is decoded,
 * thinned to at most [StickerFormats.MAX_ANIMATION_FRAMES] frames whose delays add up to the
 * same duration, scaled to the largest side the pixel budget allows, and written back as a GIF,
 * the one animated format the pure-Kotlin codecs can write with transparency. The work runs on
 * the caller's dispatcher and stops between frames when the caller is cancelled.
 */
internal class StickerAnimationNormalizer {

    suspend fun normalize(bytes: ByteArray, mimeType: String): AppResult<NormalizedSticker, StickerLibraryError> {
        val info = try {
            ImageKodec.probe(bytes)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return AppResult.Failure(StickerLibraryError.UnsupportedFile)
        }
        if (!info.isDecodable || info.width <= 0 || info.height <= 0) {
            return AppResult.Failure(StickerLibraryError.UnsupportedFile)
        }
        if (info.frameCount <= 1 || info.isWithinBudget()) {
            if (bytes.size > StickerFormats.MAX_BYTES) return AppResult.Failure(StickerLibraryError.FileTooLarge)
            return AppResult.Success(NormalizedSticker(bytes, mimeType))
        }
        if (info.frameCount > MAX_SOURCE_FRAMES) return AppResult.Failure(StickerLibraryError.AnimationTooLong)
        if (info.width.toLong() * info.height * info.frameCount > MAX_SOURCE_PIXELS) {
            return AppResult.Failure(StickerLibraryError.AnimationTooLong)
        }
        return try {
            val context = currentCoroutineContext()
            val animation = ImageKodec.decodeAnimation(bytes, maxFrames = MAX_SOURCE_FRAMES) { context.ensureActive() }
            encodeWithinBudget(thinFrames(animation, StickerFormats.MAX_ANIMATION_FRAMES))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            AppResult.Failure(StickerLibraryError.ProcessingFailed)
        }
    }

    /** Scales to the largest side the pixel budget allows and steps down until the file fits. */
    private suspend fun encodeWithinBudget(
        animation: KiteAnimation,
    ): AppResult<NormalizedSticker, StickerLibraryError> {
        val frames = animation.frames.size
        val firstSide = OUTPUT_SIDES.indexOfFirst { side ->
            val (width, height) = fitWithinSide(animation.width, animation.height, side)
            width.toLong() * height * frames <= StickerFormats.MAX_ANIMATION_PIXELS
        }.coerceAtLeast(0)
        for (index in firstSide..OUTPUT_SIDES.lastIndex) {
            currentCoroutineContext().ensureActive()
            val side = OUTPUT_SIDES[index]
            val scaled = animation.scaledTo(side)
            val encoded = ImageKodec.encodeGif(scaled, dither = true)
            if (encoded.size <= StickerFormats.MAX_BYTES) {
                return AppResult.Success(NormalizedSticker(encoded, StickerFormats.GIF))
            }
        }
        return AppResult.Failure(StickerLibraryError.FileTooLarge)
    }

    private fun ImageInfo.isWithinBudget(): Boolean =
        frameCount <= StickerFormats.MAX_ANIMATION_FRAMES &&
            width <= StickerFormats.MAX_DIMENSION &&
            height <= StickerFormats.MAX_DIMENSION &&
            width.toLong() * height * frameCount <= StickerFormats.MAX_ANIMATION_PIXELS

    private suspend fun KiteAnimation.scaledTo(side: Int): KiteAnimation {
        if (width <= side && height <= side) return this
        val frames = frames.map { frame ->
            currentCoroutineContext().ensureActive()
            KiteFrame(frame.bitmap.scaled(side, side), frame.delayMillis, frame.delayRawCentiseconds)
        }
        val first = frames.first().bitmap
        return KiteAnimation(first.width, first.height, frames, loopCount)
    }

    private companion object {
        /** Output sides tried in order: the largest the pixel budget allows first, smaller if the file is too big. */
        val OUTPUT_SIDES = intArrayOf(512, 448, 384, 320, 256, 192, 128)

        /** An animation longer than this is refused rather than thinned beyond recognition. */
        const val MAX_SOURCE_FRAMES = 600

        /** The most decoded pixels an import may hold at once (four bytes each) while it is thinned. */
        const val MAX_SOURCE_PIXELS = 24_000_000L
    }
}

/**
 * Keeps at most [maxFrames] frames spread evenly over the animation; every kept frame takes over
 * the delays of the frames dropped after it, so the thinned animation lasts as long as the original.
 */
internal fun thinFrames(animation: KiteAnimation, maxFrames: Int): KiteAnimation {
    val source = animation.frames
    if (source.size <= maxFrames || maxFrames < 1) return animation
    val kept = ArrayList<KiteFrame>(maxFrames)
    val starts = IntArray(maxFrames + 1) { index -> (index.toLong() * source.size / maxFrames).toInt() }
    for (index in 0 until maxFrames) {
        val start = starts[index]
        val end = starts[index + 1].coerceAtLeast(start + 1).coerceAtMost(source.size)
        var delay = 0L
        for (frame in start until end) delay += source[frame].delayMillis
        val frame = source[start]
        kept += KiteFrame(frame.bitmap, delay.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), frame.delayRawCentiseconds)
    }
    return KiteAnimation(animation.width, animation.height, kept, animation.loopCount)
}

/** The size of an image of [width] × [height] scaled to fit [side] without upscaling. */
internal fun fitWithinSide(width: Int, height: Int, side: Int): Pair<Int, Int> {
    if (width <= side && height <= side) return width to height
    val scale = side.toFloat() / maxOf(width, height)
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}
