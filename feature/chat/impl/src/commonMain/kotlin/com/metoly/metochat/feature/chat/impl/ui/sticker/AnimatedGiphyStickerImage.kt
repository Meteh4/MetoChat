package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import co.touchlab.kermit.Logger
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteAnimation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

private const val MAX_FRAME_COUNT = 120
private const val MAX_DIMENSION = 1_024
private const val MAX_TOTAL_PIXELS = 6_000_000L
private const val MIN_FRAME_DELAY_MILLIS = 20
private val log = Logger.withTag("GiphyStickerImage")

/** Decodes a GIPHY rendition only for this visible composition; bytes/frames are never cached. */
@Composable
internal fun AnimatedGiphyStickerImage(
    mediaBytes: ByteArray,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onDecodeFailed: () -> Unit,
    fallback: @Composable (isLoading: Boolean) -> Unit,
) {
    val result by produceState<StickerDecodeResult>(
        initialValue = StickerDecodeResult.Loading,
        key1 = mediaBytes,
    ) {
        value = withContext(Dispatchers.Default) {
            decodeStickerAnimation(mediaBytes)?.let { StickerDecodeResult.Ready(it) } ?: StickerDecodeResult.Failed
        }
    }
    val animation = (result as? StickerDecodeResult.Ready)?.animation
    if (animation == null) {
        if (result is StickerDecodeResult.Failed) {
            LaunchedEffect(mediaBytes) { onDecodeFailed() }
            fallback(false)
        } else {
            fallback(true)
        }
        return
    }

    var frameIndex by remember(animation) { mutableIntStateOf(0) }
    LaunchedEffect(animation) {
        if (animation.bitmaps.size <= 1) return@LaunchedEffect
        val loops = animation.loopCount
        var completedLoops = 0L
        while (loops == 0L || completedLoops < loops) {
            animation.bitmaps.indices.forEach { index ->
                delay(animation.delaysMillis[index].toLong())
                frameIndex = index
            }
            completedLoops++
        }
        frameIndex = animation.bitmaps.lastIndex
    }

    Image(
        bitmap = animation.bitmaps[frameIndex.coerceIn(animation.bitmaps.indices)],
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

private suspend fun decodeStickerAnimation(bytes: ByteArray): DecodedStickerAnimation? {
    val context = currentCoroutineContext()
    return try {
        val info = ImageKodec.probe(bytes)
        if (
            !info.isDecodable ||
            info.width !in 1..MAX_DIMENSION ||
            info.height !in 1..MAX_DIMENSION ||
            info.frameCount !in 1..MAX_FRAME_COUNT ||
            info.width.toLong() * info.height.toLong() * info.frameCount > MAX_TOTAL_PIXELS
        ) {
            log.w {
                "Rejected GIPHY rendition: decodable=${info.isDecodable}, " +
                    "dimensions=${info.width}x${info.height}, frames=${info.frameCount}"
            }
            return null
        }
        context.ensureActive()
        val animation: KiteAnimation = ImageKodec.decodeAnimation(
            data = bytes,
            maxFrames = info.frameCount,
            cancellationCheck = { context.ensureActive() },
        )
        context.ensureActive()
        val bitmaps = animation.frames.map { frame ->
            context.ensureActive()
            frame.bitmap.toComposeImageBitmap()
        }
        DecodedStickerAnimation(
            bitmaps = bitmaps,
            delaysMillis = animation.frames.map { it.delayMillis.coerceAtLeast(MIN_FRAME_DELAY_MILLIS) },
            loopCount = animation.loopCount,
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        log.w(error) { "ImageKodec failed to decode or convert a GIPHY rendition" }
        null
    }
}

private sealed interface StickerDecodeResult {
    data object Loading : StickerDecodeResult
    data object Failed : StickerDecodeResult
    class Ready(val animation: DecodedStickerAnimation) : StickerDecodeResult
}

private class DecodedStickerAnimation(
    val bitmaps: List<ImageBitmap>,
    val delaysMillis: List<Int>,
    val loopCount: Long,
)
