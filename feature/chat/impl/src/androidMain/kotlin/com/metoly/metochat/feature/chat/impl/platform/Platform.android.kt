@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.compose.rememberCameraPickerLauncher
import io.github.vinceglb.filekit.dialogs.shareFile

@Composable
internal actual fun rememberCameraLauncher(onResult: (PlatformFile?) -> Unit): (() -> Unit)? {
    val launcher = rememberCameraPickerLauncher(onResult = onResult)
    return remember(launcher) { { launcher.launch() } }
}

/** ExoPlayer plays paths, `content://` URIs and URLs as they are. */
internal actual fun playableUri(uri: String): String = uri

/** `content://` URIs stay readable while the app runs (the grant lasts for the activity). */
internal actual val pickedDocumentsNeedCopy: Boolean = false

internal actual fun externalMapUri(latitude: Double, longitude: Double, label: String?): String {
    val point = "${coordinate(latitude)},${coordinate(longitude)}"
    val query = if (label != null) "$point(${percentEncode(label)})" else point
    return "geo:$point?q=$query"
}

internal actual val canShareFiles: Boolean = true

/** ExoPlayer decodes from the keyframe to the exact position asked for. */
internal actual val videoSeeksAreExact: Boolean = true

internal actual val sendsOnEnterKey: Boolean = false

internal actual suspend fun shareFile(path: String) {
    FileKit.shareFile(PlatformFile(path))
}

@Suppress("unused") // ExoPlayer takes audio focus by itself.
internal actual fun startVideoSound(onInterruption: () -> Unit): Unit = Unit

@Suppress("unused") // Nothing to give back: ExoPlayer owns the audio focus.
internal actual fun stopVideoSound(): Unit = Unit
