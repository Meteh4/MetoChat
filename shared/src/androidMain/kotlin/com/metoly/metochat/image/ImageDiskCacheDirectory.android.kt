@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.PlatformContext
import okio.Path
import okio.Path.Companion.toOkioPath

internal actual fun imageDiskCacheDirectory(context: PlatformContext): Path =
    context.cacheDir.resolve(IMAGE_CACHE_DIRECTORY_NAME).toOkioPath()
