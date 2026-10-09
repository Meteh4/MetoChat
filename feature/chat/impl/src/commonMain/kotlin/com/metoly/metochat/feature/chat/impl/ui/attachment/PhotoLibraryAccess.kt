package com.metoly.metochat.feature.chat.impl.ui.attachment

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberAppSettingsOpener
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.core.ui.permission.rememberPhotoSelectionEditor

/**
 * What the recent photos of the attachment panel need from the system.
 *
 * @property request asks for photo access (at the moment the user taps "Allow access").
 * @property openSettings opens the app's system settings after a refusal; `null` where there are none.
 * @property editSelection changes the shared photos while access is limited; `null` where photos
 *   cannot be shared partially.
 */
@Stable
internal class PhotoLibraryAccess(
    val request: () -> Unit,
    val openSettings: (() -> Unit)?,
    val editSelection: (() -> Unit)?,
)

/** [onGranted] reloads the recent photos, [onDenied] remembers the refusal. */
@Composable
internal fun rememberPhotoLibraryAccess(onGranted: () -> Unit, onDenied: () -> Unit): PhotoLibraryAccess {
    val request = rememberPermissionRequest(AppPermission.PhotoLibrary) { granted -> if (granted) onGranted() else onDenied() }
    val openSettings = rememberAppSettingsOpener()
    val editSelection = rememberPhotoSelectionEditor(onFinished = onGranted)
    return remember(request, openSettings, editSelection) { PhotoLibraryAccess(request, openSettings, editSelection) }
}
