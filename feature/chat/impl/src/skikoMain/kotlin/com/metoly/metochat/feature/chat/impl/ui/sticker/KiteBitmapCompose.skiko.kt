@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import io.github.yuroyami.imagekodec.KiteBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/** Skia conversion shared by Desktop/JVM and iOS Compose targets. */
internal actual fun KiteBitmap.toComposeImageBitmap(): ImageBitmap {
    val redAt = if (ColorType.N32 == ColorType.BGRA_8888) 2 else 0
    val blueAt = 2 - redAt
    val bytes = ByteArray(argb.size * 4)
    var at = 0
    for (pixel in argb) {
        val alpha = pixel ushr 24
        if (alpha != 0) {
            var red = (pixel ushr 16) and 0xFF
            var green = (pixel ushr 8) and 0xFF
            var blue = pixel and 0xFF
            if (alpha != 0xFF) {
                red = multiplyDivide255(red, alpha)
                green = multiplyDivide255(green, alpha)
                blue = multiplyDivide255(blue, alpha)
            }
            bytes[at + redAt] = red.toByte()
            bytes[at + 1] = green.toByte()
            bytes[at + blueAt] = blue.toByte()
            bytes[at + 3] = alpha.toByte()
        }
        at += 4
    }
    val info = ImageInfo(width, height, ColorType.N32, ColorAlphaType.PREMUL)
    val bitmap = Bitmap()
    check(bitmap.installPixels(info, bytes, width * 4)) { "Skia refused a ${width}x$height raster" }
    bitmap.setImmutable()
    return bitmap.asComposeImageBitmap()
}

private fun multiplyDivide255(color: Int, alpha: Int): Int {
    val product = color * alpha + 128
    return (product + (product ushr 8)) ushr 8
}
