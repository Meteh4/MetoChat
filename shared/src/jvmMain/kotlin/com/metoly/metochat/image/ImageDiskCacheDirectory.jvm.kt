@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.PlatformContext
import okio.FileSystem
import okio.Path

@Suppress("unused") // Desktop uses the system temporary directory; expect/actual contract requires context.
internal actual fun imageDiskCacheDirectory(context: PlatformContext): Path =
    FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "metochat" / IMAGE_CACHE_DIRECTORY_NAME
