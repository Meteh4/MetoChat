package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import io.github.vinceglb.filekit.PlatformFile
import java.io.File

@Composable
internal actual fun rememberCameraLauncher(onResult: (PlatformFile?) -> Unit): (() -> Unit)? = null

internal actual fun playableUri(uri: String): String =
    if (uri.contains("://")) uri else File(uri).toURI().toString()

internal actual val pickedDocumentsNeedCopy: Boolean = false

internal actual fun externalMapUri(latitude: Double, longitude: Double, label: String?): String =
    openStreetMapUrl(latitude, longitude)

internal actual val canShareFiles: Boolean = false

/** The macOS player seeks with AVPlayer's default tolerance: to the nearest keyframe. */
internal actual val videoSeeksAreExact: Boolean = false

internal actual val sendsOnEnterKey: Boolean = true

internal actual suspend fun shareFile(path: String) {
    throw UnsupportedOperationException("Desktop has no share sheet")
}
