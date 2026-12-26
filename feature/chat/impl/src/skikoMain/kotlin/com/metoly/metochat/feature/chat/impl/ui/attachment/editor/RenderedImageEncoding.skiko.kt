@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import coil3.request.ImageRequest
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Skia encoding shared by Desktop/JVM and iOS Compose targets. */
internal actual fun ImageBitmap.encode(format: RenderedImageFormat, quality: Int): ByteArray {
    val encodedFormat = when (format) {
        RenderedImageFormat.Jpeg -> EncodedImageFormat.JPEG
        RenderedImageFormat.Png -> EncodedImageFormat.PNG
    }
    val image = Image.makeFromBitmap(asSkiaBitmap())
    return checkNotNull(image.encodeToData(encodedFormat, quality)) { "The photo could not be encoded" }.bytes
}

internal actual fun ImageRequest.Builder.softwareBitmap(): ImageRequest.Builder = this
