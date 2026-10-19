@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.platform

import io.github.vinceglb.filekit.FileKit

/** Application id of the desktop app; names its data and cache directories. */
private const val DESKTOP_APP_ID = "MetoChat"

/**
 * Desktop-only setup that Android and iOS do automatically. Call once at the start of `main`,
 * before [com.metoly.metochat.di.initKoin].
 */
fun initDesktopPlatform() {
    // Gives FileKit (picked files, caches of media messages) the app's directories.
    FileKit.init(appId = DESKTOP_APP_ID)
}
