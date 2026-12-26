@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.ui.graphics.ImageBitmap
import coil3.request.ImageRequest

/** The file formats an edited photo is rendered to. */
internal enum class RenderedImageFormat(val mimeType: String, val extension: String) {
    Jpeg("image/jpeg", "jpg"),
    Png("image/png", "png"),
}

/** Encodes a rendered photo with the platform's own encoder; [quality] is the JPEG quality (0..100). */
internal expect fun ImageBitmap.encode(format: RenderedImageFormat, quality: Int): ByteArray

/**
 * Asks for a bitmap that can be drawn into an offscreen raster. Android's hardware bitmaps cannot
 * be read back by a software canvas; other platforms have nothing to change.
 */
internal expect fun ImageRequest.Builder.softwareBitmap(): ImageRequest.Builder
