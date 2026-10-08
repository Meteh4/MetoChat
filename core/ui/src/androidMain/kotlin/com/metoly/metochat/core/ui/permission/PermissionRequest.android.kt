package com.metoly.metochat.core.ui.permission

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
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
        // Approximate location is enough to share a place, so any grant counts.
        currentOnResult(results.values.any { it })
    }
    return remember(context, permissions, launcher) {
        {
            val alreadyGranted = permissions.any {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
            if (alreadyGranted) currentOnResult(true) else launcher.launch(permissions)
        }
    }
}

private fun AppPermission.manifestPermissions(): Array<String> = when (this) {
    AppPermission.Microphone -> arrayOf(Manifest.permission.RECORD_AUDIO)
    AppPermission.Location -> arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
}
