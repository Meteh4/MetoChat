@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import coil3.request.ImageRequest
import coil3.request.allowHardware
import java.io.ByteArrayOutputStream

internal actual fun ImageBitmap.encode(format: RenderedImageFormat, quality: Int): ByteArray {
    val compressFormat = when (format) {
        RenderedImageFormat.Jpeg -> Bitmap.CompressFormat.JPEG
        RenderedImageFormat.Png -> Bitmap.CompressFormat.PNG
    }
    return ByteArrayOutputStream().use { stream ->
        check(asAndroidBitmap().compress(compressFormat, quality, stream)) { "The photo could not be encoded" }
        stream.toByteArray()
    }
}

internal actual fun ImageRequest.Builder.softwareBitmap(): ImageRequest.Builder = allowHardware(false)
