@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * One file this device downloaded and kept.
 *
 * @property path identifies the file across messages: the same photo forwarded into two chats is
 *   one file here, and deleting it deletes one copy.
 * @property size its size on this device, e.g. "4.9 MB".
 * @property sizeBytes the actual size, used to calculate the storage breakdown.
 * @property downloadedAt the day it arrived, symbolic so the row can say "Today" in any language.
 * @property savedToDevice it was also saved to the device gallery, which the list says out loud:
 *   the device holds it twice, once for the app and once for the user, and deleting it here leaves
 *   the gallery's copy alone.
 */
@Immutable
@Serializable
internal data class StoredFileUi(
    val path: String,
    val fileName: String,
    val kind: MediaFileKind,
    val size: String,
    val downloadedAt: DateLabel,
    val savedToDevice: Boolean,
    val sizeBytes: Long = 0L,
)

/**
 * The storage screen: what the app holds, the space it takes, and what the user has marked for
 * deletion.
 *
 * @property summary the space all the files take together, e.g. "128.4 MB"; empty while there are
 *   none, so the screen does not claim "0 B" of a device it has not counted yet.
 */
@Immutable
@Serializable
internal data class StorageUiState(
    val files: ImmutableList<StoredFileUi> = persistentListOf(),
    val summary: String = "",
    val isLoading: Boolean = true,
    val isSelectionMode: Boolean = false,
    val selectedPaths: ImmutableList<String> = persistentListOf(),
    val isDeleting: Boolean = false,
    val isDeleteAllConfirmationVisible: Boolean = false,
)

@Serializable
internal sealed interface StorageAction {

    /**
     * Starts choosing files to delete: a long press on a row (with its [path] already marked), or
     * the top bar's select action (with none).
     */
    @Serializable
    data class EnterSelectionMode(val path: String? = null) : StorageAction

    @Serializable
    data object ExitSelectionMode : StorageAction

    @Serializable
    data class ToggleFile(val path: String) : StorageAction

    @Serializable
    data object SelectAll : StorageAction

    /** Deletes what is marked; the list follows the store, so rows go as their files are forgotten. */
    @Serializable
    data object DeleteSelected : StorageAction

    /** Asks before deleting everything: it is a lot of space to lose to one tap. */
    @Serializable
    data object DeleteAllClicked : StorageAction

    @Serializable
    data object DeleteAllConfirmed : StorageAction

    @Serializable
    data object DeleteAllDismissed : StorageAction
}
