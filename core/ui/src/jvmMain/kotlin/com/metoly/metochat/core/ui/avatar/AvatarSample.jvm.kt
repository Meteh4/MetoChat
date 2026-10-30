package com.metoly.metochat.core.ui.avatar

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.Image
import coil3.toBitmap

// The avatar's fixed-size Coil request already bounds the decoded image dimensions.
internal actual fun avatarSampleBitmap(image: Image): ImageBitmap = image.toBitmap().asComposeImageBitmap()
