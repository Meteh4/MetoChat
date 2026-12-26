package com.metoly.metochat.core.ui.avatar

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.BitmapImage
import coil3.Image
import coil3.toBitmap

// The fixed-size avatar request bounds this bitmap. Hardware bitmaps need a software copy to read.
internal actual fun avatarSampleBitmap(image: Image): ImageBitmap {
    val bitmap = if (image is BitmapImage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && image.bitmap.config == Bitmap.Config.HARDWARE) {
            requireNotNull(image.bitmap.copy(Bitmap.Config.ARGB_8888, false))
        } else {
            image.bitmap
        }
    } else {
        image.toBitmap(width = image.width, height = image.height, config = Bitmap.Config.ARGB_8888)
    }
    return bitmap.asImageBitmap()
}
