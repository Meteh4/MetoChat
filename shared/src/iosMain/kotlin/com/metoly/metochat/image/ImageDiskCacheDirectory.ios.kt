@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.PlatformContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

internal actual fun imageDiskCacheDirectory(context: PlatformContext): Path {
    val cachesDirectory = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String
    return cachesDirectory?.toPath()?.div(IMAGE_CACHE_DIRECTORY_NAME)
        ?: (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / IMAGE_CACHE_DIRECTORY_NAME)
}
