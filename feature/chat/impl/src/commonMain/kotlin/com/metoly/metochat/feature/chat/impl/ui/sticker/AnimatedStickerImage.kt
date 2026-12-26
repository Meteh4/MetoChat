@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.model.media.MediaSource
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteAnimation
import io.github.yuroyami.imagekodec.scaled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

private const val MAX_FRAME_COUNT = 150
private const val MAX_DIMENSION = 1_024
private const val MAX_TOTAL_PIXELS = 8_000_000L
private const val MAX_RENDER_DIMENSION = 512
private const val MAX_CACHED_ANIMATIONS = 8
private const val MAX_CACHED_ANIMATION_BYTES = 32L * 1024 * 1024
private const val MIN_FRAME_DELAY_MILLIS = 20
private const val BYTES_PER_PIXEL = 4L
private val decodedStickerCache = BoundedLruCache<MediaSource, DecodedStickerAnimation>(
    maxEntries = MAX_CACHED_ANIMATIONS,
    maxWeight = MAX_CACHED_ANIMATION_BYTES,
    weightOf = DecodedStickerAnimation::memoryBytes,
)
private val log = Logger.withTag("AnimatedStickerImage")

/**
 * Decodes an uploaded sticker only when scrolling settles, and reuses bounded decoded frames when
 * a virtualized message row comes back into view. Frame updates pause during scrolling so animated
 * stickers do not compete with the list for the frame budget.
 */
@Composable
internal fun AnimatedStickerImage(
    source: MediaSource,
    mediaBytes: ByteArray,
    isScrolling: () -> Boolean,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onDecodeFailed: () -> Unit,
    fallback: @Composable (isLoading: Boolean) -> Unit,
) {
    // Observe scrolling in this leaf, not the message row that hosts the sticker.
    val scrolling = isScrolling()
    var result by remember(source, mediaBytes) { mutableStateOf<StickerDecodeResult>(StickerDecodeResult.Loading) }
    LaunchedEffect(source, mediaBytes, scrolling) {
        if (scrolling || result !is StickerDecodeResult.Loading) return@LaunchedEffect
        val cached = decodedStickerCache.get(source)
        if (cached != null) {
            result = StickerDecodeResult.Ready(cached)
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.Default) { decodeStickerAnimation(mediaBytes) }
        result = if (decoded == null) {
            StickerDecodeResult.Failed
        } else {
            decodedStickerCache.put(source, decoded)
            StickerDecodeResult.Ready(decoded)
        }
    }

    val animation = (result as? StickerDecodeResult.Ready)?.animation
    if (animation == null) {
        if (result is StickerDecodeResult.Failed) {
            LaunchedEffect(source, mediaBytes) { onDecodeFailed() }
            fallback(false)
        } else {
            // While moving, show Coil's poster image rather than a shimmer while decode is deferred.
            fallback(!scrolling)
        }
        return
    }

    var frameIndex by remember(animation) { mutableIntStateOf(0) }
    val currentIsScrolling = rememberUpdatedState(scrolling)
    LaunchedEffect(animation) {
        val lastIndex = animation.bitmaps.lastIndex
        if (lastIndex == 0) return@LaunchedEffect

        val loops = animation.loopCount
        var visibleIndex = 0
        var completedLoops = 0L
        while (loops == 0L || completedLoops < loops) {
            if (currentIsScrolling.value) {
                snapshotFlow { currentIsScrolling.value }.first { scrolling -> !scrolling }
            }
            delay(animation.delaysMillis[visibleIndex].milliseconds)
            // A gesture that began during the delay pauses the sequence at its current frame.
            if (currentIsScrolling.value) continue

            if (visibleIndex == lastIndex) {
                if (loops != 0L) completedLoops++
                if (loops != 0L && completedLoops >= loops) break
                visibleIndex = 0
            } else {
                visibleIndex++
            }
            frameIndex = visibleIndex
        }
        frameIndex = lastIndex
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
                "Rejected sticker image: decodable=${info.isDecodable}, " +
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
            frame.bitmap.scaled(MAX_RENDER_DIMENSION, MAX_RENDER_DIMENSION).toComposeImageBitmap()
        }
        DecodedStickerAnimation(
            bitmaps = bitmaps,
            delaysMillis = animation.frames.map { it.delayMillis.coerceAtLeast(MIN_FRAME_DELAY_MILLIS) },
            loopCount = animation.loopCount,
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        log.w(error) { "ImageKodec failed to decode or convert a sticker image" }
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
) {
    val memoryBytes: Long = bitmaps.sumOf { bitmap -> bitmap.width.toLong() * bitmap.height * BYTES_PER_PIXEL }
}
