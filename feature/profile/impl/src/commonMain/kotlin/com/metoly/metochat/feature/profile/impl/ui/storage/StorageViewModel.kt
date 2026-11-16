@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.domain.media.usecase.DeleteAllStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.DeleteStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.ObserveStoredMediaUseCase
import com.metoly.metochat.core.model.media.StoredMediaFile
import com.metoly.metochat.core.model.media.downloadedAt
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.time.Clock
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import kotlinx.datetime.minus

/** How long the store is followed after the screen goes away (the app's convention). */
private const val STOP_TIMEOUT_MILLIS = 5_000L

/**
 * What this device holds of its conversations' files, and the space it takes (ADR 0014).
 *
 * The list follows the store rather than being told about it: a download that finishes appears, a
 * deleted file disappears, and neither has to reach this screen. Deleting is all the screen asks
 * for, and deleting everything is asked about first.
 */
internal class StorageViewModel(
    observeStoredMedia: ObserveStoredMediaUseCase,
    private val deleteStoredMedia: DeleteStoredMediaUseCase,
    private val deleteAllStoredMedia: DeleteAllStoredMediaUseCase,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val selection = MutableStateFlow(Selection())
    private val isDeleting = MutableStateFlow(false)
    private val isConfirmingDeleteAll = MutableStateFlow(false)

    val state: StateFlow<StorageUiState> = combine(
        observeStoredMedia()
            .map<List<StoredMediaFile>, Store> { files -> Store.Loaded(files) }
            .onStart { emit(Store.Loading) },
        selection,
        isDeleting,
        isConfirmingDeleteAll,
    ) { store, marked, deleting, confirming ->
        val zone = timeZone()
        val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
        val files = store.files
        val validPaths = files.mapTo(HashSet()) { it.path }
        val activeSelectedPaths = marked.paths.filter { it in validPaths }
        StorageUiState(
            files = files.map { it.toFileUi(zone, today) }.toImmutableList(),
            summary = if (files.isEmpty()) "" else MediaFormatter.fileSize(files.sumOf { it.sizeBytes }),
            isLoading = store is Store.Loading,
            isSelectionMode = marked.isActive && files.isNotEmpty(),
            selectedPaths = activeSelectedPaths.toImmutableList(),
            isDeleting = deleting,
            isDeleteAllConfirmationVisible = confirming,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), StorageUiState())

    fun onAction(action: StorageAction) {
        when (action) {
            is StorageAction.EnterSelectionMode ->
                selection.value = Selection(isActive = true, paths = listOfNotNull(action.path))
            StorageAction.ExitSelectionMode -> selection.value = Selection()
            is StorageAction.ToggleFile -> selection.update { it.toggled(action.path) }
            StorageAction.SelectAll -> selection.update { it.withEveryFile(state.value.files) }
            StorageAction.DeleteSelected -> deleteSelected()
            StorageAction.DeleteAllClicked -> isConfirmingDeleteAll.value = true
            StorageAction.DeleteAllConfirmed -> deleteEverything()
            StorageAction.DeleteAllDismissed -> isConfirmingDeleteAll.value = false
        }
    }

    private fun deleteSelected() {
        val paths = state.value.selectedPaths.ifEmpty { selection.value.paths }
        if (paths.isEmpty()) return
        deleteWhile { paths.forEach { deleteStoredMedia(it) } }
    }

    private fun deleteEverything() {
        deleteWhile { deleteAllStoredMedia() }
    }

    /** One deletion at a time: the wait is shown, and the selection goes with what it deleted. */
    private fun deleteWhile(delete: suspend () -> Unit) {
        if (!isDeleting.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                delete()
            } finally {
                isDeleting.value = false
                isConfirmingDeleteAll.value = false
                selection.value = Selection()
            }
        }
    }
}

/** Which files are marked; [isActive] is what puts the list in its selection appearance. */
private data class Selection(val isActive: Boolean = false, val paths: List<String> = emptyList()) {

    /** Marking the last file off ends the selection: the list goes back to being a list. */
    fun toggled(path: String): Selection {
        val next = if (path in paths) paths - path else paths + path
        return if (next.isEmpty()) Selection() else copy(paths = next)
    }

    fun withEveryFile(files: List<StoredFileUi>): Selection =
        Selection(isActive = true, paths = files.map { it.path })
}

/** The store before its first answer and after each one, so an empty list is never shown too early. */
private sealed interface Store {
    val files: List<StoredMediaFile>

    data object Loading : Store {
        override val files: List<StoredMediaFile> = emptyList()
    }

    data class Loaded(override val files: List<StoredMediaFile>) : Store
}

private fun StoredMediaFile.toFileUi(timeZone: TimeZone, today: LocalDate): StoredFileUi {
    val moment = downloadedAt
    val day = MetoDateTimeFormatter.localDate(moment, timeZone)
    return StoredFileUi(
        path = path,
        fileName = fileName,
        kind = kind,
        size = MediaFormatter.fileSize(sizeBytes),
        sizeBytes = sizeBytes,
        // The row is this file's only date, so the day has to be spelled out. `listTimestamp` was
        // borrowed here until P00-119 and its contract is the chat list — a clock time for today, a
        // bare weekday anywhere inside the last week — which reads correctly only in a list that is
        // grouped by day. This list is not: a file saved last Thursday rendered as "Thu" with
        // nothing to place it, and one saved today as a time under no heading at all. Today and
        // Yesterday stay, because the "Manage by date" sheet on this same screen uses those words.
        downloadedAt = when (day) {
            today -> DateLabel.Today
            today.minus(1, DateTimeUnit.DAY) -> DateLabel.Yesterday
            else -> DateLabel.Text(day.format(dayMonthYearShort))
        },
        savedToDevice = savedToDevice,
    )
}

/** "3 Oct 2025": the abbreviated form [MetoDateTimeFormatter] uses for dates outside the current year. */
private val dayMonthYearShort = LocalDate.Format {
    day(padding = Padding.NONE)
    char(' ')
    monthName(MonthNames.ENGLISH_ABBREVIATED)
    char(' ')
    year()
}
