@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
// Wildcards: Objective-C category members (e.g. CIImage.extent, CIFilter.filterWithName, NSData.create) are Kotlin extensions.
import platform.CoreGraphics.*
import platform.CoreImage.*
import platform.CoreVideo.kCVPixelFormatType_OneComponent8
import platform.Foundation.*
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.Vision.VNGeneratePersonSegmentationRequest
import platform.Vision.VNGeneratePersonSegmentationRequestQualityLevelAccurate
import platform.Vision.VNImageRequestHandler
import platform.Vision.VNPixelBufferObservation
import platform.posix.memcpy

/** Apple Vision foreground matte, computed on-device without sending the image off the device. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosStickerBackgroundRemover : StickerBackgroundRemover {

    private val log = Logger.withTag("StickerCutoutIOS")

    override val isSupported: Boolean = true

    override suspend fun removeBackground(imageBytes: ByteArray): AppResult<ByteArray, StickerLibraryError> =
        withContext(Dispatchers.Default) {
            if (imageBytes.isEmpty()) return@withContext AppResult.Failure(StickerLibraryError.FileUnreadable)
            try {
                val sourceImage = UIImage(data = imageBytes.toNSData())
                val cgImage = sourceImage.CGImage
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                val request = VNGeneratePersonSegmentationRequest().apply {
                    qualityLevel = VNGeneratePersonSegmentationRequestQualityLevelAccurate
                    outputPixelFormat = kCVPixelFormatType_OneComponent8
                }
                val handler = VNImageRequestHandler(cGImage = cgImage, options = emptyMap<Any?, Any?>())
                if (!handler.performRequests(listOf(request), error = null)) {
                    return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                }
                val observation = request.results?.firstOrNull() as? VNPixelBufferObservation
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                val foreground = CIImage(cGImage = cgImage)
                val mask = CIImage(cVPixelBuffer = observation.pixelBuffer).let { rawMask ->
                    val maskWidth = rawMask.extent.useContents { size.width }
                    val maskHeight = rawMask.extent.useContents { size.height }
                    val fgWidth = foreground.extent.useContents { size.width }
                    val fgHeight = foreground.extent.useContents { size.height }
                    if (maskWidth > 0.0 && maskHeight > 0.0 && (maskWidth != fgWidth || maskHeight != fgHeight)) {
                        rawMask.imageByApplyingTransform(
                            CGAffineTransformMakeScale(fgWidth / maskWidth, fgHeight / maskHeight),
                        )
                    } else {
                        rawMask
                    }
                }
                val transparent = CIImage(color = CIColor(red = 0.0, green = 0.0, blue = 0.0, alpha = 0.0))
                    .imageByCroppingToRect(foreground.extent)
                val filter = CIFilter.filterWithName("CIBlendWithMask")
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                filter.setValue(foreground, forKey = kCIInputImageKey)
                filter.setValue(transparent, forKey = kCIInputBackgroundImageKey)
                filter.setValue(mask, forKey = kCIInputMaskImageKey)
                val output = filter.outputImage
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                val outputCgImage = CIContext(options = null).createCGImage(output, fromRect = foreground.extent)
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                val outputData = try {
                    UIImagePNGRepresentation(UIImage(cGImage = outputCgImage))
                } finally {
                    CGImageRelease(outputCgImage)
                } ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                AppResult.Success(outputData.toByteArray())
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                log.w(error) { "Vision could not remove the sticker photo background" }
                AppResult.Failure(StickerLibraryError.ProcessingFailed)
            }
        }

    private fun ByteArray.toNSData(): NSData = usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
    }

    private fun NSData.toByteArray(): ByteArray {
        val result = ByteArray(length.toInt())
        if (result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0), bytes, length) }
        return result
    }
}
