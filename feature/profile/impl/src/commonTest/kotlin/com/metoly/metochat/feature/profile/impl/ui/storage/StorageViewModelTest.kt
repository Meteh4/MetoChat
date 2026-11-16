@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.domain.media.usecase.DeleteAllStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.DeleteStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.ObserveStoredMediaUseCase
import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.StoredMediaFile
import com.metoly.metochat.core.ui.time.DateLabel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone

/**
 * The storage list follows the device's store: it is never told about a download or a deletion, it
 * reads what the store holds — and a deletion is a deletion of the copy, never of a message.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StorageViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val store = FakeStore()
    private val now = Instant.parse("2026-10-08T12:00:00Z")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /**
     * The state is shared while subscribed, so a test keeps a collector alive for it — exactly what
     * the screen would do — and reads what the store has become.
     */
    private fun TestScope.createViewModel(collectState: Boolean = true): StorageViewModel {
        val viewModel = StorageViewModel(
            observeStoredMedia = ObserveStoredMediaUseCase(store),
            deleteStoredMedia = DeleteStoredMediaUseCase(store),
            deleteAllStoredMedia = DeleteAllStoredMediaUseCase(store),
            clock = object : Clock {
                override fun now(): Instant = now
            },
            timeZone = { TimeZone.UTC },
        )
        if (collectState) backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }

    private fun file(path: String, sizeBytes: Long, kind: MediaFileKind = MediaFileKind.Image) = StoredMediaFile(
        path = path,
        localPath = "/files/media/${path.replace('/', '_')}",
        fileName = "MetoChat-20261008-120000.${if (kind == MediaFileKind.Video) "mp4" else "jpg"}",
        kind = kind,
        mimeType = null,
        sizeBytes = sizeBytes,
        downloadedAtMicros = now.epochSeconds * 1_000_000,
        savedToDevice = false,
    )

    @Test
    fun theListShowsWhatTheStoreHolds() = runTest(dispatcher) {
        val viewModel = createViewModel()

        store.files.value = listOf(file("c/u/1/0.jpg", 486_000), file("c/u/2/0.mp4", 8_400_000, MediaFileKind.Video))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertEquals(listOf("c/u/1/0.jpg", "c/u/2/0.mp4"), state.files.map { it.path })
        assertEquals("8.5 MB", state.summary)
        assertEquals(listOf("475 KB", "8.0 MB"), state.files.map { it.size })
        assertEquals(listOf(486_000L, 8_400_000L), state.files.map { it.sizeBytes })
        assertEquals(
            listOf(StorageKindSummary(MediaFileKind.Image, 1, 486_000), StorageKindSummary(MediaFileKind.Video, 1, 8_400_000)),
            storageBreakdown(state.files),
        )
        assertEquals(listOf(DateLabel.Today, DateLabel.Today), state.files.map { it.downloadedAt })
    }

    @Test
    fun storageBreakdownGroupsRealBytesAndHandlesZeroSize() {
        fun stored(path: String, kind: MediaFileKind, bytes: Long) = StoredFileUi(
            path = path,
            fileName = path,
            kind = kind,
            size = "0 B",
            downloadedAt = DateLabel.Today,
            savedToDevice = false,
            sizeBytes = bytes,
        )
        val files = listOf(
            stored("a", MediaFileKind.Image, 120),
            stored("b", MediaFileKind.Image, 80),
            stored("c", MediaFileKind.Document, 0),
        )
        assertEquals(
            listOf(StorageKindSummary(MediaFileKind.Image, 2, 200), StorageKindSummary(MediaFileKind.Document, 1, 0)),
            storageBreakdown(files),
        )
        assertTrue(storageBreakdown(emptyList()).isEmpty())
    }

    @Test
    fun nothingIsClaimedBeforeTheStoreAnswers() = runTest(dispatcher) {
        val viewModel = createViewModel(collectState = false)

        // The first answer has not arrived: the screen waits rather than saying "nothing here".
        assertTrue(viewModel.state.value.isLoading)
        assertEquals("", viewModel.state.value.summary)
        assertTrue(viewModel.state.value.files.isEmpty())
    }

    @Test
    fun aMarkedFileIsDeletedAndLeavesTheList() = runTest(dispatcher) {
        val viewModel = createViewModel()
        store.files.value = listOf(file("c/u/1/0.jpg", 486_000), file("c/u/2/0.mp4", 8_400_000))
        advanceUntilIdle()

        viewModel.onAction(StorageAction.EnterSelectionMode("c/u/1/0.jpg"))
        viewModel.onAction(StorageAction.DeleteSelected)
        advanceUntilIdle()

        assertEquals(listOf("c/u/1/0.jpg"), store.deleted)
        assertEquals(listOf("c/u/2/0.mp4"), viewModel.state.value.files.map { it.path })
        assertEquals("8.0 MB", viewModel.state.value.summary)
        // The selection went with what it deleted: the list is a list again.
        assertFalse(viewModel.state.value.isSelectionMode)
        assertFalse(viewModel.state.value.isDeleting)
    }

    @Test
    fun markingTheLastFileOffEndsTheSelection() = runTest(dispatcher) {
        val viewModel = createViewModel()
        store.files.value = listOf(file("c/u/1/0.jpg", 486_000))
        advanceUntilIdle()

        viewModel.onAction(StorageAction.EnterSelectionMode("c/u/1/0.jpg"))
        // The state is shared and produced on the test dispatcher, so the action has to be *run* before the
        // row can answer -- every other case in this file advances first (see the delete case above). Without
        // this the assertion below reads the pre-action state and fails while the guarantee it tests holds:
        // Selection.toggled ends the selection when the last file is unmarked, exactly as its own doc says.
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isSelectionMode)

        viewModel.onAction(StorageAction.ToggleFile("c/u/1/0.jpg"))
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isSelectionMode)
        assertTrue(viewModel.state.value.selectedPaths.isEmpty())
    }

    @Test
    fun selectAllMarksEveryFile() = runTest(dispatcher) {
        val viewModel = createViewModel()
        store.files.value = listOf(file("c/u/1/0.jpg", 1_000), file("c/u/2/0.jpg", 2_000))
        advanceUntilIdle()

        viewModel.onAction(StorageAction.EnterSelectionMode())
        viewModel.onAction(StorageAction.SelectAll)
        advanceUntilIdle()

        assertEquals(listOf("c/u/1/0.jpg", "c/u/2/0.jpg"), viewModel.state.value.selectedPaths)
    }

    @Test
    fun deletingEverythingIsAskedAboutFirst() = runTest(dispatcher) {
        val viewModel = createViewModel()
        store.files.value = listOf(file("c/u/1/0.jpg", 486_000))
        advanceUntilIdle()

        viewModel.onAction(StorageAction.DeleteAllClicked)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isDeleteAllConfirmationVisible)
        assertEquals(0, store.deleteAllCount)

        viewModel.onAction(StorageAction.DeleteAllDismissed)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.isDeleteAllConfirmationVisible)
        assertEquals(0, store.deleteAllCount)

        viewModel.onAction(StorageAction.DeleteAllClicked)
        viewModel.onAction(StorageAction.DeleteAllConfirmed)
        advanceUntilIdle()

        assertEquals(1, store.deleteAllCount)
        assertTrue(viewModel.state.value.files.isEmpty())
        assertFalse(viewModel.state.value.isDeleteAllConfirmationVisible)
    }

    @Test
    fun duplicateDeleteSelectedActionsRunOnlyOnceWhileDeletionIsInFlight() = runTest(dispatcher) {
        val viewModel = createViewModel()
        store.files.value = listOf(file("c/u/1/0.jpg", 486_000))
        advanceUntilIdle()

        viewModel.onAction(StorageAction.EnterSelectionMode("c/u/1/0.jpg"))
        advanceUntilIdle()

        viewModel.onAction(StorageAction.DeleteSelected)
        viewModel.onAction(StorageAction.DeleteSelected)
        advanceUntilIdle()

        assertEquals(listOf("c/u/1/0.jpg"), store.deleted)
        assertFalse(viewModel.state.value.isDeleting)
    }

    @Test
    fun selectedPathsArePrunedWhenStoreRemovesFileExternally() = runTest(dispatcher) {
        val viewModel = createViewModel()
        store.files.value = listOf(file("c/u/1/0.jpg", 1_000), file("c/u/2/0.jpg", 2_000))
        advanceUntilIdle()

        viewModel.onAction(StorageAction.EnterSelectionMode())
        viewModel.onAction(StorageAction.SelectAll)
        advanceUntilIdle()
        assertEquals(listOf("c/u/1/0.jpg", "c/u/2/0.jpg"), viewModel.state.value.selectedPaths)

        store.files.value = listOf(file("c/u/2/0.jpg", 2_000))
        advanceUntilIdle()

        assertEquals(listOf("c/u/2/0.jpg"), viewModel.state.value.selectedPaths)
    }
}

/** The device's store, as this screen sees it: a list that follows what it is told, and a tally. */
private class FakeStore : MediaFileRepository {

    val files = MutableStateFlow<List<StoredMediaFile>>(emptyList())
    val deleted = mutableListOf<String>()
    var deleteAllCount = 0

    override suspend fun localFileFor(path: String): String? = files.value.firstOrNull { it.path == path }?.localPath

    override fun storedFiles(): Flow<List<StoredMediaFile>> = files

    override suspend fun ensureDownloaded(
        path: String,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String?,
        sizeBytes: Long?,
        key: FileKey?,
        manifest: AttachmentManifest?,
        onProgress: (Float?) -> Unit,
    ): AppResult<String, MediaError> = AppResult.Failure(MediaError.Network)

    override suspend fun delete(path: String) {
        deleted += path
        files.value = files.value.filterNot { it.path == path }
    }

    override suspend fun deleteAll() {
        deleteAllCount++
        files.value = emptyList()
    }

    override suspend fun markSavedToDevice(path: String) = Unit
}
