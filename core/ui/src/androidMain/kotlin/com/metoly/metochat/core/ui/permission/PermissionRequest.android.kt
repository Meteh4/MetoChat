package com.metoly.metochat.core.ui.permission

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

@Composable
public actual fun rememberPermissionRequest(
    permission: AppPermission,
    onResult: (granted: Boolean) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    val permissions = remember(permission) { permission.manifestPermissions() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        // Approximate location is enough to share a place, and selected photos are enough to
        // show them, so any grant counts.
        currentOnResult(results.values.any { it })
    }
    return remember(context, permissions, launcher) {
        {
            val alreadyGranted = when {
                permissions.isNotEmpty() -> permissions.any {
                    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                }
                // Nothing to ask on this Android version: the app's notification switch in the system
                // settings decides. Reporting "granted" while the system hides the notifications
                // would make the settings screen lie to the user.
                permission == AppPermission.Notifications ->
                    NotificationManagerCompat.from(context).areNotificationsEnabled()
                else -> true
            }
            when {
                alreadyGranted -> currentOnResult(true)
                // Nothing to ask for, and the system does not allow it: only its settings can.
                permissions.isEmpty() -> currentOnResult(false)
                else -> launcher.launch(permissions)
            }
        }
    }
}

private fun AppPermission.manifestPermissions(): Array<String> = when (this) {
    AppPermission.Microphone -> arrayOf(Manifest.permission.RECORD_AUDIO)
    AppPermission.Location -> arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
    AppPermission.PhotoLibrary -> photoLibraryPermissions()
    // Android 10+ lets apps add to the shared collections (MediaStore) without a permission.
    AppPermission.SaveMedia -> if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
        arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    } else {
        emptyArray()
    }
    // Android 13+ asks the user; older versions have no runtime permission (the settings screen
    // still decides whether a notification is shown at all).
    AppPermission.Notifications -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        emptyArray()
    }
}

/** Android 14+ lets the user pick the shared photos (READ_MEDIA_VISUAL_USER_SELECTED). */
internal fun photoLibraryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}
