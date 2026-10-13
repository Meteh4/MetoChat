package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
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
import com.metoly.metochat.feature.profile.impl.resources.storage_file_count
import com.metoly.metochat.feature.profile.impl.resources.storage_hint
import com.metoly.metochat.feature.profile.impl.resources.storage_select
import com.metoly.metochat.feature.profile.impl.resources.storage_select_all
import com.metoly.metochat.feature.profile.impl.resources.storage_selected_count
import com.metoly.metochat.feature.profile.impl.resources.storage_title
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val VEIL_ALPHA = 0.4f

/** The files this device downloaded from its conversations, and the space they take (ADR 0014). */
@Composable
internal fun StorageDestination(
    onBack: () -> Unit,
    viewModel: StorageViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    StorageScreen(state = state, onAction = viewModel::onAction, onBack = onBack)
}

/**
 * What the app holds: the space it takes, every file with its size and the day it arrived, and the
 * deletions — one file at a time by marking it, or all of them after a question.
 *
 * A deletion veils the list rather than emptying it mid-gesture: the files go as the store forgets
 * them, and the screen never shows "nothing here" for the moment it takes to free the space.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StorageScreen(
    state: StorageUiState,
    onAction: (StorageAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = { StorageTopBar(state = state, onAction = onAction, onBack = onBack) },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                // The whole area is waiting on the store: the morphing indicator, not a spinner.
                state.isLoading -> MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                state.files.isEmpty() -> EmptyStorage(modifier = Modifier.align(Alignment.Center))
                else -> StorageList(state = state, onAction = onAction)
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
private fun StorageList(state: StorageUiState, onAction: (StorageAction) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(MetoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        item(key = "summary", contentType = "summary") {
            StorageSummary(total = state.summary, fileCount = state.files.size)
        }
        items(state.files, key = { it.path }, contentType = { "file" }) { file ->
            StorageFileRow(
                file = file,
                isSelectionMode = state.isSelectionMode,
                isSelected = file.path in state.selectedPaths,
                onToggle = { onAction(StorageAction.ToggleFile(file.path)) },
                onStartSelection = { onAction(StorageAction.EnterSelectionMode(file.path)) },
            )
        }
    }
}

/** The space first — it is the number the user came for — then what it is made of and what for. */
@Composable
private fun StorageSummary(total: String, fileCount: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme

    MetoGlassSurface(modifier = modifier.fillMaxWidth().padding(bottom = MetoSpacing.md)) {
        Column(modifier = Modifier.padding(MetoSpacing.lg), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(text = total, style = MaterialTheme.typography.headlineMedium)
            Text(
                text = pluralStringResource(Res.plurals.storage_file_count, fileCount, fileCount),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            Text(
                text = stringResource(Res.string.storage_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyStorage(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(MetoSpacing.xxl).widthIn(max = MetoSpacing.formMaxWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Icon(
            painter = painterResource(MetoIcons.PhotoLibrary),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MetoSpacing.xxxl),
        )
        Text(
            text = stringResource(Res.string.storage_empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(Res.string.storage_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The top bar answers to what the user is doing: leaving, or choosing. While choosing it counts the
 * marked files and offers the two answers — mark them all, or delete the ones marked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StorageTopBar(state: StorageUiState, onAction: (StorageAction) -> Unit, onBack: () -> Unit) {
    val isSelecting = state.isSelectionMode
    val selectedCount = state.selectedPaths.size
    val hasFiles = state.files.isNotEmpty()

    TopAppBar(
        title = {
            Text(
                text = if (isSelecting) {
                    stringResource(Res.string.storage_selected_count, selectedCount)
                } else {
                    stringResource(Res.string.storage_title)
                },
            )
        },
        navigationIcon = {
            IconButton(onClick = { if (isSelecting) onAction(StorageAction.ExitSelectionMode) else onBack() }) {
                Icon(
                    painter = painterResource(if (isSelecting) MetoIcons.Close else MetoIcons.ArrowBack),
                    contentDescription = stringResource(
                        if (isSelecting) Res.string.storage_close_selection else Res.string.storage_back,
                    ),
                )
            }
        },
        actions = {
            if (isSelecting) {
                IconButton(onClick = { onAction(StorageAction.SelectAll) }, enabled = hasFiles) {
                    Icon(
                        painter = painterResource(MetoIcons.DoneAll),
                        contentDescription = stringResource(Res.string.storage_select_all),
                    )
                }
                IconButton(
                    onClick = { onAction(StorageAction.DeleteSelected) },
                    enabled = selectedCount > 0 && !state.isDeleting,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Delete),
                        contentDescription = stringResource(Res.string.storage_delete_selected),
                    )
                }
            } else {
                IconButton(onClick = { onAction(StorageAction.EnterSelectionMode()) }, enabled = hasFiles) {
                    Icon(
                        painter = painterResource(MetoIcons.DoneAll),
                        contentDescription = stringResource(Res.string.storage_select),
                    )
                }
                IconButton(onClick = { onAction(StorageAction.DeleteAllClicked) }, enabled = hasFiles && !state.isDeleting) {
                    Icon(
                        painter = painterResource(MetoIcons.Delete),
                        contentDescription = stringResource(Res.string.storage_delete_all),
                    )
                }
            }
        },
    )
}

@Composable
private fun DeleteAllDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.storage_delete_all_title)) },
        text = { Text(stringResource(Res.string.storage_delete_all_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.storage_delete_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.storage_cancel)) }
        },
    )
}
