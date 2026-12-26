@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.ImageFormat
import io.github.vinceglb.filekit.compressImage

/**
 * Re-encodes a photo for sending: applies the EXIF orientation, fits it into
 * [maxDimension]×[maxDimension] and drops all metadata (GPS position, camera serial, ...).
 */
internal fun interface ImageCompressor {

    /** @param keepTransparency encode as PNG instead of JPEG. */
    suspend fun compress(bytes: ByteArray, keepTransparency: Boolean, maxDimension: Int, quality: Int): ByteArray
}

internal class FileKitImageCompressor : ImageCompressor {
    override suspend fun compress(bytes: ByteArray, keepTransparency: Boolean, maxDimension: Int, quality: Int): ByteArray =
        FileKit.compressImage(
            bytes = bytes,
            imageFormat = if (keepTransparency) ImageFormat.PNG else ImageFormat.JPEG,
            quality = quality,
            maxWidth = maxDimension,
            maxHeight = maxDimension,
        )
}
