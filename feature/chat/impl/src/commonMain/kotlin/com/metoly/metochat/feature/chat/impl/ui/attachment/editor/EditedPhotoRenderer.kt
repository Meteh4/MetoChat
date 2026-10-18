@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import co.touchlab.kermit.Logger
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.write
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * Bakes a photo's edits into a new file in the app's cache: the photo is decoded at the size the
 * app sends (so an edited photo is capped at [MessageLimits.MAX_IMAGE_DIMENSION]), drawn through
 * the same [drawEditedPhoto] the editor shows, and encoded as JPEG — or PNG when the original was
 * one, so transparency and sharp graphics survive. Returns `null` when anything fails; the caller
 * tells the user and keeps the original.
 */
internal suspend fun renderEditedPhoto(
    context: PlatformContext,
    source: LocalFile,
    edits: ImageEditsUi,
    textMeasurer: TextMeasurer,
): LocalFile? = try {
    val painter = loadPainter(context, source) ?: error("The photo could not be decoded")
    val bitmap = rasterise(painter, edits, textMeasurer)
    val format = if (source.isPng) RenderedImageFormat.Png else RenderedImageFormat.Jpeg
    val bytes = withContext(Dispatchers.Default) { bitmap.encode(format, RENDER_JPEG_QUALITY) }
    withContext(Dispatchers.IO) { writeRendered(source, format, bytes) }
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (e: Exception) {
    Logger.withTag(TAG).w(e) { "An edited photo could not be rendered" }
    null
}

private suspend fun loadPainter(context: PlatformContext, source: LocalFile): Painter? {
    val request = ImageRequest.Builder(context)
        .data(MediaSource.Local(source.uri))
        .size(MessageLimits.MAX_IMAGE_DIMENSION)
        .softwareBitmap()
        .build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
    val painter = result.image.asPainter(context)
    return painter.takeIf { it.intrinsicSize.isSpecified() }
}

private fun rasterise(painter: Painter, edits: ImageEditsUi, textMeasurer: TextMeasurer): ImageBitmap {
    val intrinsic = painter.intrinsicSize
    val output = edits.outputSize(intrinsic.width.roundToInt(), intrinsic.height.roundToInt())
    val bitmap = ImageBitmap(output.width, output.height)
    val size = Size(output.width.toFloat(), output.height.toFloat())
    CanvasDrawScope().draw(Density(RENDER_DENSITY), LayoutDirection.Ltr, Canvas(bitmap), size) {
        val footprint = footprintFor(Rect(0f, 0f, size.width, size.height), edits.shownCrop)
        clipRect { drawEditedPhoto(painter, edits, footprint, textMeasurer) }
    }
    return bitmap
}

@OptIn(ExperimentalUuidApi::class)
private suspend fun writeRendered(source: LocalFile, format: RenderedImageFormat, bytes: ByteArray): LocalFile {
    val folder = FileKit.cacheDir / RENDERED_FOLDER / Uuid.random().toString()
    folder.createDirectories()
    val name = source.name.substringBeforeLast('.').ifBlank { FALLBACK_NAME } + "." + format.extension
    val file = folder / name.replace('/', '_')
    file.write(bytes)
    return LocalFile(uri = file.path, name = name, sizeBytes = bytes.size.toLong(), mimeType = format.mimeType)
}

private val LocalFile.isPng: Boolean
    get() = mimeType.equals(RenderedImageFormat.Png.mimeType, ignoreCase = true) ||
        name.endsWith(".png", ignoreCase = true)

private fun Size.isSpecified(): Boolean = this != Size.Unspecified && width >= 1f && height >= 1f

private const val TAG = "EditedPhotoRenderer"
private const val RENDERED_FOLDER = "edited"
private const val FALLBACK_NAME = "photo"
private const val RENDER_JPEG_QUALITY = 95
private const val RENDER_DENSITY = 1f
