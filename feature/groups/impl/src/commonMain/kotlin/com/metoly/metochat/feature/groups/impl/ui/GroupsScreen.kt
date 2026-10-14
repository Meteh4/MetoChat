package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.group.MAX_GROUP_PHOTO_SOURCE_BYTES
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_cancel
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave_confirm
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_error_invalid_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_error_photo_too_large
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_body
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_title
import com.metoly.metochat.feature.groups.impl.resources.groups_title
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.delete
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.mimeType
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.size
import io.github.vinceglb.filekit.write
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun GroupsDestination(
    onOpenChat: (conversationId: String) -> Unit,
    viewModel: GroupsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val groupPhotoPicker = rememberFilePickerLauncher(
        type = FileKitType.Image,
        mode = FileKitMode.Single,
    ) { selected ->
        selected?.let { platformFile ->
            scope.launch {
                val sourceSize = runCatching { platformFile.size() }.getOrDefault(-1L)
                if (sourceSize > MAX_GROUP_PHOTO_SOURCE_BYTES) {
                    toastState.show(getString(Res.string.groups_error_photo_too_large), MetoToastKind.Error)
                    return@launch
                }
                try {
                    val photo = platformFile.toGroupPhotoFile()
                    viewModel.onAction(GroupsAction.GroupPhotoSelected(photo))
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    val message = if (exception is GroupPhotoTooLargeException) {
                        Res.string.groups_error_photo_too_large
                    } else {
                        Logger.withTag("GroupsScreen").w(exception) { "Copying a selected group photo failed" }
                        Res.string.groups_error_invalid_photo
                    }
                    toastState.show(getString(message), MetoToastKind.Error)
                }
            }
        }
    }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is GroupsEffect.OpenChat -> onOpenChat(effect.conversationId)
            is GroupsEffect.ShowGroupError -> scope.launch {
                toastState.show(getString(effect.error.message()), MetoToastKind.Error)
            }
            is GroupsEffect.ShowFriendError -> scope.launch {
                toastState.show(getString(effect.error.groupsMessage()), MetoToastKind.Error)
            }
        }
    }

    GroupsScreen(
        state = state,
        toastState = toastState,
        onOpenChat = onOpenChat,
        onAction = viewModel::onAction,
        onPickGroupPhoto = { groupPhotoPicker.launch() },
    )
}

/** The Groups tab: offline-first group list and entry points for chat and group management. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupsScreen(
    state: GroupsUiState,
    toastState: MetoToastState,
    onOpenChat: (conversationId: String) -> Unit,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val bottomBarInset = LocalMetoBottomBarInset.current
    val backdrop = rememberMetoBackdropState()
    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                TopAppBar(title = { Text(stringResource(Res.string.groups_title)) })
                OfflineBanner(isOffline = state.isOffline)
            }
        },
        // Home's navigation bar covers the bottom inset.
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Top,
        ),
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val contentPadding = PaddingValues(
            start = innerPadding.calculateStartPadding(layoutDirection) + MetoSpacing.lg,
            top = innerPadding.calculateTopPadding() + MetoSpacing.sm,
            end = innerPadding.calculateEndPadding(layoutDirection) + MetoSpacing.lg,
            bottom = bottomBarInset + MetoSpacing.lg,
        )
        Box(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
                GroupList(
                    state = state,
                    contentPadding = contentPadding,
                    onOpenChat = onOpenChat,
                    onAction = onAction,
                )
            }
            // Glass blurs what is drawn behind it, so the button sits here beside the list, as
            // ChatScreen draws its glass, instead of in the Scaffold's FAB slot: that slot is a
            // separate subcomposition outside the backdrop source's subtree.
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                MetoGlassFab(
                    onClick = { onAction(GroupsAction.CreateClicked) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = MetoSpacing.lg, bottom = bottomBarInset + MetoSpacing.lg),
                    shape = CircleShape,
                    size = MetoSpacing.floatingActionButtonSize,
                    // MetoGlassFab's glass is the message field's by default; only the icon
                    // colour is the brand accent here.
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Add),
                        contentDescription = stringResource(Res.string.groups_create_group),
                    )
                }
            }

            // Feedback on the whole screen, so it is drawn last: nothing covers a toast.
            MetoToastHost(
                state = toastState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomBarInset + MetoSpacing.md)
                    .padding(horizontal = MetoSpacing.lg),
            )
        }
    }

    when (val dialog = state.dialog) {
        is GroupDialogUi.Create -> CreateGroupSheet(dialog, onAction)
        is GroupDialogUi.Manage -> ManageGroupSheet(dialog, onAction, onPickGroupPhoto)
        is GroupDialogUi.ConfirmLeave -> AlertDialog(
            onDismissRequest = { onAction(GroupsAction.DismissDialog) },
            title = {
                Text(
                    stringResource(
                        Res.string.groups_leave_title,
                        dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
                    ),
                )
            },
            text = { Text(stringResource(Res.string.groups_leave_body)) },
            confirmButton = {
                TextButton(
                    onClick = { onAction(GroupsAction.ConfirmLeave) },
                    enabled = !dialog.isLeaving,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    if (dialog.isLeaving) CircularProgressIndicator(
                        Modifier.size(MetoSpacing.lg + MetoSpacing.xxs),
                        strokeWidth = MetoSpacing.xxs,
                    )
                    else Text(stringResource(Res.string.groups_action_leave_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { onAction(GroupsAction.DismissDialog) }, enabled = !dialog.isLeaving) {
                    Text(stringResource(Res.string.groups_action_cancel))
                }
            },
        )
        null -> Unit
    }
}

@OptIn(ExperimentalUuidApi::class)
private suspend fun PlatformFile.toGroupPhotoFile(): LocalFile = withContext(Dispatchers.IO) {
    val displayName = name
    val detectedMimeType = mimeType()?.toString()
    val folder = FileKit.cacheDir / GROUP_PHOTO_PICKER_CACHE / Uuid.random().toString()
    try {
        folder.createDirectories()
        val safeName = displayName.replace('/', '_').ifBlank { GROUP_PHOTO_FALLBACK_NAME }
        val copy = folder / safeName
        copy.write(this@toGroupPhotoFile)
        val sizeBytes = copy.size()
        if (sizeBytes <= 0) throw IllegalStateException("The selected group photo could not be read")
        if (sizeBytes > MAX_GROUP_PHOTO_SOURCE_BYTES) throw GroupPhotoTooLargeException()
        LocalFile(
            uri = copy.path,
            name = displayName.ifBlank { GROUP_PHOTO_FALLBACK_NAME },
            sizeBytes = sizeBytes,
            mimeType = detectedMimeType,
        )
    } catch (exception: CancellationException) {
        withContext(NonCancellable) { folder.delete(mustExist = false, recursively = true) }
        throw exception
    } catch (exception: Exception) {
        withContext(NonCancellable) { folder.delete(mustExist = false, recursively = true) }
        throw exception
    }
}

private class GroupPhotoTooLargeException : IllegalArgumentException()

private const val GROUP_PHOTO_PICKER_CACHE: String = "picked-group-photos"
private const val GROUP_PHOTO_FALLBACK_NAME: String = "group-photo"
