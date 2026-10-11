package com.metoly.metochat.core.data.sticker

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreImage.CIColor
import platform.CoreImage.CIContext
import platform.CoreImage.CIFilter
import platform.CoreImage.CIImage
import platform.CoreImage.kCIInputBackgroundImageKey
import platform.CoreImage.kCIInputImageKey
import platform.CoreImage.kCIInputMaskImageKey
import platform.Foundation.NSData
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.Vision.VNGeneratePersonSegmentationRequest
import platform.Vision.VNGeneratePersonSegmentationRequestQualityLevelAccurate
import platform.Vision.VNImageRequestHandler
import platform.Vision.VNPixelBufferObservation
import platform.CoreVideo.kCVPixelFormatType_OneComponent8
import platform.posix.memcpy

/** Apple Vision foreground matte, computed on-device without sending the image off the device. */
@OptIn(ExperimentalForeignApi::class)
internal class IosStickerBackgroundRemover : StickerBackgroundRemover {

    private val log = Logger.withTag("StickerCutoutIOS")

    override val isSupported: Boolean = true

    override suspend fun removeBackground(imageBytes: ByteArray): AppResult<ByteArray, StickerLibraryError> =
        withContext(Dispatchers.Default) {
            if (imageBytes.isEmpty()) return@withContext AppResult.Failure(StickerLibraryError.FileUnreadable)
            try {
                val sourceImage = UIImage(data = imageBytes.toNSData())
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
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
                val foreground = CIImage(cgImage = cgImage)
                val mask = CIImage(cvPixelBuffer = observation.pixelBuffer)
                val transparent = CIImage(color = CIColor.clear).imageByCroppingToRect(foreground.extent)
                val filter = CIFilter.filterWithName("CIBlendWithMask")
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                filter.setValue(foreground, forKey = kCIInputImageKey)
                filter.setValue(transparent, forKey = kCIInputBackgroundImageKey)
                filter.setValue(mask, forKey = kCIInputMaskImageKey)
                val output = filter.outputImage
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                val outputCgImage = CIContext(options = null).createCGImage(output, fromRect = foreground.extent)
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
                val outputData = UIImagePNGRepresentation(UIImage(cGImage = outputCgImage))
                    ?: return@withContext AppResult.Failure(StickerLibraryError.ProcessingFailed)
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
