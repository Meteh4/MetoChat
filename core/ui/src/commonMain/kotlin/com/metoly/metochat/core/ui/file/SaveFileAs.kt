@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.file

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import co.touchlab.kermit.Logger
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import io.github.vinceglb.filekit.write
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "SaveFileAs"

/**
 * "Save as" for a local file: the system's file-saving dialog lets the user choose the folder and
 * the name (suggested: the file's own), then the file is copied there off the main thread. Returns
 * the function that starts it with the local path and the suggested name.
 *
 * Shared across `feature:chat:impl` (saving attachments) and `feature:profile:impl` (saving DSAR
 * `.zip` personal data archives, ADR 0037; `COMPONENT_RULES.md` R-COMP-2).
 */
@Composable
public fun rememberSaveFileAs(
    onSaved: () -> Unit,
    onFailed: () -> Unit,
): (path: String, fileName: String) -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnFailed by rememberUpdatedState(onFailed)
    // The file waiting for a destination; saveable, as the dialog may outlive the activity.
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
        onError = { error ->
            Logger.withTag(TAG).w(error) { "The save dialog failed" }
            pendingPath = null
            currentOnFailed()
        },
    ) { destination ->
        val source = pendingPath
        pendingPath = null
        // Canceled by the user: nothing to report.
        if (destination == null || source == null) return@rememberFileSaverLauncher
        scope.launch {
            if (copyFile(source, destination)) currentOnSaved() else currentOnFailed()
        }
    }
    return remember(launcher) {
        { path, fileName ->
            pendingPath = path
            val dot = fileName.lastIndexOf('.')
            val (name, extension) = if (dot > 0 && dot < fileName.lastIndex) {
                fileName.substring(0, dot) to fileName.substring(dot + 1)
            } else {
                fileName to null
            }
            launcher.launch(suggestedName = name, defaultExtension = extension)
        }
    }
}

private suspend fun copyFile(source: String, destination: PlatformFile): Boolean = withContext(Dispatchers.IO) {
    try {
        destination.write(PlatformFile(source))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.withTag(TAG).w(e) { "Copying the file to the chosen place failed" }
        false
    }
}
