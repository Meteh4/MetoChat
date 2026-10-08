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
