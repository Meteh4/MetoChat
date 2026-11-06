@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import io.github.vinceglb.filekit.PlatformFile

/**
 * Returns a function that opens the camera to take a photo (the result is `null` when the user
 * cancels), or `null` on platforms without a camera UI (desktop), where the option is hidden.
 */
@Composable
internal expect fun rememberCameraLauncher(onResult: (PlatformFile?) -> Unit): (() -> Unit)?

/**
 * [uri] of a local media file ([com.metoly.metochat.core.model.media.MediaSource.Local]) or an
 * HTTPS URL, in the form the platform media players accept (iOS needs `file://` URLs for paths).
 */
internal expect fun playableUri(uri: String): String

/**
 * Whether picked documents must be copied into the app before the picker's access ends. iOS
 * grants access to files of other providers (iCloud Drive, …) only temporarily.
 */
internal expect val pickedDocumentsNeedCopy: Boolean

/**
 * A link that opens [latitude], [longitude] in the platform's maps app (any app that handles
 * `geo:` on Android, Apple Maps on iOS); see [openStreetMapUrl] for the web fallback.
 */
internal expect fun externalMapUri(latitude: Double, longitude: Double, label: String?): String

/** Whether the platform has a share sheet; desktop has none, so "Share" is hidden there. */
internal expect val canShareFiles: Boolean

/**
 * Whether the platform's video player lands a seek on the time asked for. ExoPlayer (Android)
 * and the iOS player (a zero-tolerance seek) do; the desktop player seeks with AVPlayer's default
 * tolerance and lands on the nearest keyframe, which can be seconds before the target — before
 * the end, for a seek to the end.
 */
internal expect val videoSeeksAreExact: Boolean

/**
 * Whether Enter sends a message and Shift+Enter starts a new line, as in desktop chat apps. On
 * phones Enter is the keyboard's new-line key and the send button sends.
 */
internal expect val sendsOnEnterKey: Boolean

/**
 * Opens the system share sheet for the local file at [path] (a path or platform URI). Throws when
 * the sheet cannot be shown.
 */
internal expect suspend fun shareFile(path: String)

/**
 * Starts the platform's audio setup for a video that is playing: on iOS the audio session moves to
 * a playback category, so the sound is not silenced by the Ring/Silent switch and an incoming call
 * pauses the video instead of talking over it ([onInterruption]).
 *
 * ExoPlayer takes audio focus by itself on Android and the desktop player has no session to
 * configure, so there this is a no-op.
 */
internal expect fun startVideoSound(onInterruption: () -> Unit)

/** Gives the audio session back, so other apps' music may resume (iOS). */
internal expect fun stopVideoSound()
