@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
// `setCategory(…, error = null)` and `setActive(…, error = null)` take an `NSError` out-pointer.
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.compose.rememberCameraPickerLauncher
import io.github.vinceglb.filekit.dialogs.shareFile
// Wildcard: Objective-C category members of AVAudioSession (setCategory, setActive) are Kotlin
// extensions.
import platform.AVFAudio.*
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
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

internal actual suspend fun shareFile(path: String) {
    FileKit.shareFile(PlatformFile(path))
}

/**
 * The observer that turns an interruption (a call, Siri) into a pause; installed once and kept,
 * because the notification has no per-video listener on iOS.
 */
private var videoSoundInterruptionObserver: Any? = null

/** What an interruption should pause: the video playing now, not the one that asked first. */
private var onVideoSoundInterruption: (() -> Unit)? = null

/**
 * Playback category, so a video's sound behaves like a video player's: it is heard with the
 * Ring/Silent switch on (which only the ambient categories respect), and an interruption pauses
 * the video rather than mixing with it. The voice recorder switches the session to play-and-record
 * while it records and deactivates it afterwards, so this is set again for every video.
 */
internal actual fun startVideoSound(onInterruption: () -> Unit) {
    onVideoSoundInterruption = onInterruption
    val session = AVAudioSession.sharedInstance()
    session.setCategory(AVAudioSessionCategoryPlayback, error = null)
    session.setActive(true, error = null)
    if (videoSoundInterruptionObserver == null) {
        videoSoundInterruptionObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVAudioSessionInterruptionNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification: NSNotification? ->
            val type = (notification?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue
            when (type) {
                AVAudioSessionInterruptionTypeBegan -> onVideoSoundInterruption?.invoke()
                // The system deactivated the session for the interruption: take it back, or the
                // next video would play silently.
                AVAudioSessionInterruptionTypeEnded -> session.setActive(true, error = null)
            }
        }
    }
}

/** Gives the session back, so a song the video paused resumes where the platform decides. */
internal actual fun stopVideoSound() {
    onVideoSoundInterruption = null
    AVAudioSession.sharedInstance().setActive(
        false,
        withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
        error = null,
    )
}
