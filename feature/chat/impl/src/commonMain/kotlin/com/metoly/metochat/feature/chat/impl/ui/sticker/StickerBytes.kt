@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import com.metoly.metochat.core.model.sticker.StickerFormats
import io.github.yuroyami.imagekodec.ImageFormat
import io.github.yuroyami.imagekodec.ImageKodec

/**
 * The sticker MIME type of [bytes] read from their header, `null` for anything a sticker cannot
 * be. A message's declared type is not trusted for this: what is kept must be what it says.
 */
internal fun stickerMimeTypeOf(bytes: ByteArray): String? {
    val format = try {
        ImageKodec.detect(bytes)
    } catch (_: Exception) {
        null
    }
    return when (format) {
        ImageFormat.PNG -> StickerFormats.PNG
        ImageFormat.WEBP -> StickerFormats.WEBP
        ImageFormat.GIF -> StickerFormats.GIF
        else -> null
    }
}
