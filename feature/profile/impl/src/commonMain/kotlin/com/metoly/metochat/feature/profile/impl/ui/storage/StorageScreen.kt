@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoFilterChip
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassTitlePill
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.storage_back
import com.metoly.metochat.feature.profile.impl.resources.storage_cancel
import com.metoly.metochat.feature.profile.impl.resources.storage_close_selection
import com.metoly.metochat.feature.profile.impl.resources.storage_delete_action
import com.metoly.metochat.feature.profile.impl.resources.storage_delete_all
import com.metoly.metochat.feature.profile.impl.resources.storage_delete_all_body
import com.metoly.metochat.feature.profile.impl.resources.storage_delete_all_title
import com.metoly.metochat.feature.profile.impl.resources.storage_delete_selected
import com.metoly.metochat.feature.profile.impl.resources.storage_deleting
import com.metoly.metochat.feature.profile.impl.resources.storage_empty_body
import com.metoly.metochat.feature.profile.impl.resources.storage_empty_title
import com.metoly.metochat.feature.profile.impl.resources.storage_files_section
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_all
import com.metoly.metochat.feature.profile.impl.resources.storage_manage
import com.metoly.metochat.feature.profile.impl.resources.storage_no_filter_results
import com.metoly.metochat.feature.profile.impl.resources.storage_select
import com.metoly.metochat.feature.profile.impl.resources.storage_select_all
import com.metoly.metochat.feature.profile.impl.resources.storage_selected_count
import com.metoly.metochat.feature.profile.impl.resources.storage_selection_hint
import com.metoly.metochat.feature.profile.impl.resources.storage_title
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val VEIL_ALPHA = 0.4f

/** The files this device downloaded from its conversations, and the space they take (ADR 0014). */
@Composable
internal fun StorageDestination(onBack: () -> Unit, viewModel: StorageViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    StorageScreen(state = state, onAction = viewModel::onAction, onBack = onBack)
}

/** Filtering is visual only: entering selection always shows all files so none can be selected unseen. */
@Composable
internal fun StorageScreen(
    state: StorageUiState,
    onAction: (StorageAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdrop = rememberMetoBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val topInset = with(density) { topBarHeight.toDp() }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedKind = MediaFileKind.entries.firstOrNull { it.name == filter }
    val startSelection: (String?) -> Unit = { path ->
        filter = null
        onAction(StorageAction.EnterSelectionMode(path))
    }

    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            Box(Modifier.fillMaxSize().metoBackdropSource(backdrop), contentAlignment = Alignment.TopCenter) {
                when {
                    state.isLoading -> MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                    state.files.isEmpty() -> EmptyStorage(modifier = Modifier.align(Alignment.Center))
                    else -> StorageList(
                        state = state,
                        selectedKind = if (state.isSelectionMode) null else selectedKind,
                        topInset = topInset,
                        onFilter = { filter = it?.name },
                        onAction = onAction,
                        onStartSelection = startSelection,
                        modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth).fillMaxSize(),
                    )
                }
            }
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                StorageTopBar(
                    state = state,
                    onAction = onAction,
                    onStartSelection = { startSelection(null) },
                    onBack = onBack,
                    modifier = Modifier.align(Alignment.TopCenter).widthIn(max = MetoSpacing.formMaxWidth)
                        .onSizeChanged { topBarHeight = it.height },
                )
            }
            if (state.isDeleting) {
                Box(
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = VEIL_ALPHA)),
                    contentAlignment = Alignment.Center,
                ) {
                    MetoLoadingIndicator(label = stringResource(Res.string.storage_deleting))
                }
            }
        }
    }
    if (state.isDeleteAllConfirmationVisible) {
        DeleteAllDialog(
            onConfirm = { onAction(StorageAction.DeleteAllConfirmed) },
            onDismiss = { onAction(StorageAction.DeleteAllDismissed) },
        )
    }
}

@Composable
private fun StorageList(
    state: StorageUiState,
    selectedKind: MediaFileKind?,
    topInset: Dp,
    onFilter: (MediaFileKind?) -> Unit,
    onAction: (StorageAction) -> Unit,
    onStartSelection: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val breakdown = remember(state.files) { storageBreakdown(state.files) }
    val visibleFiles = remember(state.files, selectedKind) {
        if (selectedKind == null) state.files else state.files.filter { it.kind == selectedKind }
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = MetoSpacing.lg, end = MetoSpacing.lg,
            top = topInset + MetoSpacing.sm, bottom = MetoSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        item(key = "overview", contentType = "overview") {
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg)) {
                StorageOverview(total = state.summary, fileCount = state.files.size, breakdown = breakdown)
            }
        }
        item(key = "files_caption", contentType = "caption") {
            MetoSectionCaption(
                title = stringResource(Res.string.storage_files_section),
                badge = visibleFiles.size.toString(),
                modifier = Modifier.padding(top = MetoSpacing.sm),
            )
        }
        if (!state.isSelectionMode) {
            item(key = "filters", contentType = "filters") {
                StorageFilters(selectedKind = selectedKind, onFilter = onFilter)
            }
        } else {
            item(key = "selection_hint", contentType = "caption") {
                Text(stringResource(Res.string.storage_selection_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = MetoSpacing.xs))
            }
        }
        if (visibleFiles.isEmpty()) {
            item(key = "no_results") {
                Text(stringResource(Res.string.storage_no_filter_results), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xl), textAlign = TextAlign.Center)
            }
        }
        items(visibleFiles, key = { it.path }, contentType = { "file" }) { file ->
            StorageFileRow(
                file = file,
                isSelectionMode = state.isSelectionMode,
                isSelected = file.path in state.selectedPaths,
                onToggle = { onAction(StorageAction.ToggleFile(file.path)) },
                onStartSelection = { onStartSelection(file.path) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun StorageFilters(selectedKind: MediaFileKind?, onFilter: (MediaFileKind?) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
        item(key = "all") {
            MetoFilterChip(selected = selectedKind == null, onClick = { onFilter(null) }) {
                Text(stringResource(Res.string.storage_filter_all))
            }
        }
        items(MediaFileKind.entries, key = { it.name }) { kind ->
            MetoFilterChip(selected = selectedKind == kind, onClick = { onFilter(kind) }, icon = kind.storageIcon()) {
                Text(stringResource(kind.storageLabel()))
            }
        }
    }
}

@Composable
private fun EmptyStorage(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.padding(MetoSpacing.xxl).widthIn(max = MetoSpacing.formMaxWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = colors.secondaryContainer) {
            Box(Modifier.size(MetoSpacing.xxxl), contentAlignment = Alignment.Center) {
                Icon(painterResource(MetoIcons.Storage), contentDescription = null,
                    tint = colors.onSecondaryContainer, modifier = Modifier.size(MetoSpacing.xl))
            }
        }
        Text(stringResource(Res.string.storage_empty_title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(Res.string.storage_empty_body), style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** The navigation and destructive controls remain visible above the scrolling list. */
@Composable
private fun StorageTopBar(
    state: StorageUiState,
    onAction: (StorageAction) -> Unit,
    onStartSelection: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val selecting = state.isSelectionMode
    val hasFiles = state.files.isNotEmpty() && !state.isDeleting
    Row(modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        MetoGlassIconButton(onClick = { if (selecting) onAction(StorageAction.ExitSelectionMode) else onBack() },
            enabled = !state.isDeleting, tint = MetoGlassDefaults.chromeTint) {
            Icon(painterResource(if (selecting) MetoIcons.Close else MetoIcons.ArrowBack),
                contentDescription = stringResource(if (selecting) Res.string.storage_close_selection else Res.string.storage_back))
        }
        MetoGlassTitlePill(
            title = if (selecting) stringResource(Res.string.storage_selected_count, state.selectedPaths.size)
                else stringResource(Res.string.storage_title),
            modifier = Modifier.weight(1f),
        )
        if (selecting) {
            MetoGlassIconButton(onClick = { onAction(StorageAction.SelectAll) }, enabled = hasFiles,
                tint = MetoGlassDefaults.chromeTint) {
                Icon(painterResource(MetoIcons.DoneAll), contentDescription = stringResource(Res.string.storage_select_all))
            }
            MetoGlassIconButton(onClick = { onAction(StorageAction.DeleteSelected) },
                enabled = state.selectedPaths.isNotEmpty() && !state.isDeleting, tint = MetoGlassDefaults.chromeTint) {
                Icon(painterResource(MetoIcons.Delete), contentDescription = stringResource(Res.string.storage_delete_selected),
                    tint = MaterialTheme.colorScheme.error)
            }
        } else {
            Box {
                MetoGlassIconButton(onClick = { menuOpen = true }, enabled = hasFiles, tint = MetoGlassDefaults.chromeTint) {
                    Icon(painterResource(MetoIcons.MoreVert), contentDescription = stringResource(Res.string.storage_manage))
                }
                MetoDropdownMenu(expanded = menuOpen && hasFiles, onDismissRequest = { menuOpen = false }) {
                    item(Res.string.storage_select, icon = MetoIcons.DoneAll, onClick = onStartSelection)
                    item(Res.string.storage_delete_all, icon = MetoIcons.Delete, isDestructive = true) {
                        onAction(StorageAction.DeleteAllClicked)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteAllDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.storage_delete_all_title),
        body = stringResource(Res.string.storage_delete_all_body),
        icon = MetoIcons.Delete,
        tint = MaterialTheme.colorScheme.error,
        confirm = MetoDialogAction(text = stringResource(Res.string.storage_delete_action), onClick = onConfirm, isDestructive = true),
        dismiss = MetoDialogAction(text = stringResource(Res.string.storage_cancel), onClick = onDismiss),
    )
}
