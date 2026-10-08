package com.metoly.metochat.image

import coil3.PlatformContext
import okio.FileSystem
import okio.Path

internal actual fun imageDiskCacheDirectory(context: PlatformContext): Path =
    FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "metochat" / IMAGE_CACHE_DIRECTORY_NAME
