@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import io.github.vinceglb.filekit.PlatformFile
import java.io.File

@Composable
@Suppress("SameReturnValue", "unused") // Desktop has no camera picker UI; expect/actual contract is nullable.
internal actual fun rememberCameraLauncher(onResult: (PlatformFile?) -> Unit): (() -> Unit)? = null

internal actual fun playableUri(uri: String): String =
    if (uri.contains("://")) uri else File(uri).toURI().toString()

internal actual val pickedDocumentsNeedCopy: Boolean = false

@Suppress("unused") // OpenStreetMap URL does not take a place label; expect/actual contract includes label.
internal actual fun externalMapUri(latitude: Double, longitude: Double, label: String?): String =
    openStreetMapUrl(latitude, longitude)

internal actual val canShareFiles: Boolean = false

/**
 * Only the macOS player seeks with AVPlayer's default tolerance, to the nearest keyframe
 * (`docs/upstream/composemediaplayer-macos-precise-seek.patch`); the Windows player drops the
 * frames before the target and the Linux player seeks with `GST_SEEK_FLAG_ACCURATE`.
 */
internal actual val videoSeeksAreExact: Boolean =
    !System.getProperty("os.name").orEmpty().contains("mac", ignoreCase = true)

internal actual val sendsOnEnterKey: Boolean = true

@Suppress("unused") // Desktop has no share sheet; expect/actual contract requires path.
internal actual suspend fun shareFile(path: String) {
    throw UnsupportedOperationException("Desktop has no share sheet")
}

@Suppress("unused") // Desktop has no audio session to configure.
internal actual fun startVideoSound(onInterruption: () -> Unit): Unit = Unit

@Suppress("unused") // Desktop has no audio session to give back.
internal actual fun stopVideoSound(): Unit = Unit
