@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import co.touchlab.kermit.Logger
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

/** On-device ML Kit person cutout. The bundled model never uploads the source photo. */
internal class AndroidStickerBackgroundRemover : StickerBackgroundRemover {

    private val log = Logger.withTag("StickerCutoutAndroid")

    override val isSupported: Boolean = true

    override suspend fun removeBackground(imageBytes: ByteArray): AppResult<ByteArray, StickerLibraryError> {
        val source = imageBytes.decodeWithinDimension()
            ?: return AppResult.Failure(StickerLibraryError.ProcessingFailed)
        val inputBitmap = source.fitWithin()
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        val segmenter = Segmentation.getClient(options)
        return try {
            val mask = segmenter.process(InputImage.fromBitmap(inputBitmap, 0)).await()
            val output = applyMask(inputBitmap, mask)
            if (output == null) {
                AppResult.Failure(StickerLibraryError.ProcessingFailed)
            } else {
                val bytes = ByteArrayOutputStream().use { stream ->
                    output.compress(Bitmap.CompressFormat.PNG, 100, stream)
                    stream.toByteArray()
                }
                AppResult.Success(bytes)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            log.w(error) { "ML Kit could not remove the sticker photo background" }
            AppResult.Failure(StickerLibraryError.ProcessingFailed)
        } finally {
            segmenter.close()
            if (inputBitmap !== source) inputBitmap.recycle()
            source.recycle()
        }
    }

    private fun applyMask(bitmap: Bitmap, mask: SegmentationMask): Bitmap? {
        val maskWidth = mask.width
        val maskHeight = mask.height
        if (maskWidth <= 0 || maskHeight <= 0) return null
        val probabilities = mask.buffer.duplicate().apply { rewind() }
        if (probabilities.remaining() < maskWidth * maskHeight * Float.SIZE_BYTES) return null
        val values = FloatArray(maskWidth * maskHeight)
        for (index in values.indices) values[index] = probabilities.float.coerceIn(0f, 1f)
        val source = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(source, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var foregroundPixels = 0
        for (y in 0 until bitmap.height) {
            val maskY = (y * maskHeight / bitmap.height).coerceIn(0, maskHeight - 1)
            for (x in 0 until bitmap.width) {
                val maskX = (x * maskWidth / bitmap.width).coerceIn(0, maskWidth - 1)
                val index = y * bitmap.width + x
                val confidence = values[maskY * maskWidth + maskX]
                val oldAlpha = Color.alpha(source[index])
                val alpha = (oldAlpha * confidence).toInt().coerceIn(0, 255)
                source[index] = (source[index] and 0x00FFFFFF) or (alpha shl 24)
                if (alpha > FOREGROUND_ALPHA_THRESHOLD) foregroundPixels++
            }
        }
        if (foregroundPixels < MIN_FOREGROUND_PIXELS) return null
        return createBitmap(bitmap.width, bitmap.height).apply {
            setPixels(source, 0, width, 0, 0, width, height)
        }
    }

    private fun ByteArray.decodeWithinDimension(): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(this, 0, size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > MAX_DIMENSION) sampleSize *= 2
        return BitmapFactory.decodeByteArray(
            this,
            0,
            size,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        )
    }

    private fun Bitmap.fitWithin(): Bitmap {
        val longestSide = maxOf(width, height)
        if (longestSide <= MAX_DIMENSION) return this
        val ratio = MAX_DIMENSION.toFloat() / longestSide
        val targetWidth = (width * ratio).toInt().coerceAtLeast(1)
        val targetHeight = (height * ratio).toInt().coerceAtLeast(1)
        return scale(targetWidth, targetHeight)
    }

    private suspend fun Task<SegmentationMask>.await(): SegmentationMask = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { result -> if (continuation.isActive) continuation.resume(result) }
        addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
    }

    private companion object {
        const val MAX_DIMENSION = 512
        const val FOREGROUND_ALPHA_THRESHOLD = 24
        const val MIN_FOREGROUND_PIXELS = 64
    }
}
