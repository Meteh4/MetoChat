@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.persistentListOf

private val PreviewFiles = persistentListOf(
    StoredFileUi(
        path = "c/u/1/0.jpg",
        fileName = "MetoChat-20261008-100900.jpg",
        kind = MediaFileKind.Image,
        size = "486 KB",
        sizeBytes = 497_664,
        downloadedAt = DateLabel.Today,
        savedToDevice = true,
    ),
    StoredFileUi(
        path = "c/u/2/0.mp4",
        fileName = "MetoChat-20261007-214500-1.mp4",
        kind = MediaFileKind.Video,
        size = "8.4 MB",
        sizeBytes = 8_808_038,
        downloadedAt = DateLabel.Yesterday,
        savedToDevice = false,
    ),
    StoredFileUi(
        path = "c/u/3/0.m4a",
        fileName = "MetoChat-20261005-091200.m4a",
        kind = MediaFileKind.Audio,
        size = "96 KB",
        sizeBytes = 98_304,
        downloadedAt = DateLabel.Text("5 Oct 2026"),
        savedToDevice = false,
    ),
    StoredFileUi(
        path = "c/u/4/0.pdf",
        fileName = "Midnight Jazz — café menu.pdf",
        kind = MediaFileKind.Document,
        size = "1.2 MB",
        sizeBytes = 1_258_291,
        downloadedAt = DateLabel.Text("3 Oct 2026"),
        savedToDevice = false,
    ),
)

private fun previewState(state: StorageUiState = StorageUiState()) = state.copy(
    files = PreviewFiles,
    summary = "10.2 MB",
    isLoading = false,
)

@Composable
private fun StoragePreview(state: StorageUiState, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        StorageScreen(state = state, onAction = {}, onBack = {})
    }
}

@Preview
@Composable
private fun StorageFilesDarkPreview() {
    StoragePreview(previewState(), darkTheme = true)
}

@Preview
@Composable
private fun StorageFilesLightPreview() {
    StoragePreview(previewState(), darkTheme = false)
}

/** Choosing files to delete: the kind badges give way to checkboxes and the top bar counts them. */
@Preview
@Composable
private fun StorageSelectionPreview() {
    StoragePreview(
        previewState(
            StorageUiState(
                isSelectionMode = true,
                selectedPaths = persistentListOf("c/u/1/0.jpg", "c/u/3/0.m4a"),
            ),
        ),
        darkTheme = true,
    )
}

/** Deleting everything is asked about first: it is a lot of space to lose to one tap. */
@Preview
@Composable
private fun StorageDeleteAllPreview() {
    StoragePreview(previewState(StorageUiState(isDeleteAllConfirmationVisible = true)), darkTheme = true)
}

@Preview
@Composable
private fun StorageEmptyPreview() {
    StoragePreview(StorageUiState(isLoading = false), darkTheme = false)
}

@Preview
@Composable
private fun StorageLoadingPreview() {
    StoragePreview(StorageUiState(), darkTheme = true)
}
