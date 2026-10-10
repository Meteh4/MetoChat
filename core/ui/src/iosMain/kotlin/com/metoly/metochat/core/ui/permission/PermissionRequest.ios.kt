package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
// Wildcard: Objective-C category members of AVAudioSession are Kotlin extensions.
import platform.AVFAudio.*
// Wildcard: the Photos authorization constants are top-level values.
import platform.Photos.*
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@Composable
public actual fun rememberPermissionRequest(
    permission: AppPermission,
    onResult: (granted: Boolean) -> Unit,
): () -> Unit {
    val currentOnResult by rememberUpdatedState(onResult)
    return remember(permission) {
        {
            when (permission) {
                AppPermission.Microphone -> requestMicrophone { granted -> currentOnResult(granted) }
                // CoreLocation shows its own prompt when the location is requested.
                AppPermission.Location -> currentOnResult(true)
                AppPermission.PhotoLibrary -> requestPhotoLibrary(PHAccessLevelReadWrite) { granted -> currentOnResult(granted) }
                // Saving needs only add-only access, which never reveals the user's photos.
                AppPermission.SaveMedia -> requestPhotoLibrary(PHAccessLevelAddOnly) { granted -> currentOnResult(granted) }
            }
        }
    }
}

private fun requestPhotoLibrary(accessLevel: PHAccessLevel, onResult: (Boolean) -> Unit) {
    when (PHPhotoLibrary.authorizationStatusForAccessLevel(accessLevel)) {
        PHAuthorizationStatusAuthorized, PHAuthorizationStatusLimited -> onResult(true)
        PHAuthorizationStatusNotDetermined -> PHPhotoLibrary.requestAuthorizationForAccessLevel(accessLevel) { status ->
            // The callback arrives on an arbitrary queue.
            dispatch_async(dispatch_get_main_queue()) {
                onResult(status == PHAuthorizationStatusAuthorized || status == PHAuthorizationStatusLimited)
            }
        }
        // Denied or restricted: only the Settings app can change it.
        else -> onResult(false)
    }
}

private fun requestMicrophone(onResult: (Boolean) -> Unit) {
    val session = AVAudioSession.sharedInstance()
    when (session.recordPermission) {
        AVAudioSessionRecordPermissionGranted -> onResult(true)
        AVAudioSessionRecordPermissionUndetermined -> session.requestRecordPermission { granted ->
            // The callback arrives on an arbitrary queue.
            dispatch_async(dispatch_get_main_queue()) { onResult(granted) }
        }
        else -> onResult(false)
    }
}
