@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.metoly.metochat.core.designsystem.haptics.MetoHaptics
import com.metoly.metochat.feature.chat.impl.ui.StickerCutoutUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.cutoutMaskFor
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteBitmap
import io.github.yuroyami.imagekodec.Orientation
import io.github.yuroyami.imagekodec.oriented
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns each automatic cut-out into a mask over the editor's canvas. The cut-out was made from
 * the stored pixels, so it is turned the way the photo was decoded before it is sampled.
 */
@Composable
internal fun ApplyAutoCutout(
    cutout: StickerCutoutUi?,
    source: StickerDecodeState.Ready,
    state: StickerEditorState,
    haptics: MetoHaptics,
) {
    LaunchedEffect(cutout) {
        if (cutout == null) return@LaunchedEffect
        val mask = withContext(Dispatchers.Default) {
            try {
                val decoded = ImageKodec.decode(cutout.pngBytes)
                val aligned = if (decoded.needsTurn(source)) decoded.oriented(source.orientation) else decoded
                cutoutMaskFor(aligned, source.bitmap.width, source.bitmap.height)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
        }
        if (mask != null) {
            state.applyCutoutMask(mask)
            haptics.success()
        }
    }
}

/**
 * Whether a cut-out still has the photo's stored (un-turned) pixels and needs the same turn as
 * the decoded photo. A turn that swaps the axes shows in the proportions; one that does not
 * (a half turn, a flip) cannot be told apart, and the stored pixels are assumed.
 */
private fun KiteBitmap.needsTurn(source: StickerDecodeState.Ready): Boolean {
    val orientation = source.orientation
    if (orientation == Orientation.Normal) return false
    if (!orientation.swapsAxes || source.bitmap.width == source.bitmap.height) return true
    val displayLandscape = source.bitmap.width > source.bitmap.height
    return (width > height) != displayLandscape
}

/** Decodes the picked photo once, at the editor's working size, with its EXIF turn applied. */
@Composable
internal fun rememberDecodedStickerSource(sourceBytes: ByteArray?): State<StickerDecodeState> =
    produceState(
        initialValue = if (sourceBytes == null) StickerDecodeState.Failed else StickerDecodeState.Loading,
        key1 = sourceBytes,
    ) {
        if (sourceBytes == null) return@produceState
        value = withContext(Dispatchers.Default) {
            try {
                val info = ImageKodec.probe(sourceBytes)
                val valid = info.isDecodable &&
                    info.width in 1..MAX_SOURCE_DIMENSION &&
                    info.height in 1..MAX_SOURCE_DIMENSION &&
                    info.width.toLong() * info.height <= MAX_SOURCE_PIXELS
                if (valid) {
                    val bitmap = ImageKodec.decodeScaled(
                        sourceBytes,
                        EDITOR_DECODE_SIZE,
                        EDITOR_DECODE_SIZE,
                        applyOrientation = true,
                    )
                    StickerDecodeState.Ready(bitmap, info.orientation)
                } else {
                    StickerDecodeState.Failed
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                StickerDecodeState.Failed
            }
        }
    }

internal sealed interface StickerDecodeState {
    data object Loading : StickerDecodeState
    data object Failed : StickerDecodeState
    data class Ready(val bitmap: KiteBitmap, val orientation: Orientation) : StickerDecodeState
}

private const val EDITOR_DECODE_SIZE = 1_024
private const val MAX_SOURCE_DIMENSION = 30_000
private const val MAX_SOURCE_PIXELS = 16_000_000L
