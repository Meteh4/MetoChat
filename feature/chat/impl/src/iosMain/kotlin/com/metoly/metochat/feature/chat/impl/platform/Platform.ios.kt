@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.compose.rememberCameraPickerLauncher
import io.github.vinceglb.filekit.dialogs.shareFile
import platform.Foundation.NSURL

@Composable
internal actual fun rememberCameraLauncher(onResult: (PlatformFile?) -> Unit): (() -> Unit)? {
    val launcher = rememberCameraPickerLauncher(onResult = onResult)
    return remember(launcher) { { launcher.launch() } }
}

internal actual fun playableUri(uri: String): String =
    if (uri.startsWith("/")) NSURL.fileURLWithPath(uri).absoluteString ?: "file://$uri" else uri

internal actual val pickedDocumentsNeedCopy: Boolean = true

internal actual fun externalMapUri(latitude: Double, longitude: Double, label: String?): String {
    val point = "${coordinate(latitude)},${coordinate(longitude)}"
    val query = label?.let { "&q=${percentEncode(it)}" }.orEmpty()
    return "https://maps.apple.com/?ll=$point$query"
}

internal actual val canShareFiles: Boolean = true

/** The player seeks with zero tolerance. */
internal actual val videoSeeksAreExact: Boolean = true

internal actual val sendsOnEnterKey: Boolean = false

/** iOS has no back button and no other system dismissal: the button is the only way. */
internal actual val showsHideKeyboardButton: Boolean = true

internal actual suspend fun shareFile(path: String) {
    FileKit.shareFile(PlatformFile(path))
}
