package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
// Wildcard: Objective-C category members of AVAudioSession are Kotlin extensions.
import platform.AVFAudio.*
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
            }
        }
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
