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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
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
import com.metoly.metochat.core.designsystem.component.LocalMetoToaster
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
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
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_error_create_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_error_invalid_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_error_photo_too_large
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
import org.jetbrains.compose.resources.StringResource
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
    val sheetToastState = rememberMetoToastState()
    val toaster = LocalMetoToaster.current
    val scope = rememberCoroutineScope()
    // A modal sheet hides the screen beneath it, so feedback that concerns an open sheet is shown
    // inside it. The rest (the list that cannot load; a new group that opened, but whose photo
    // did not make it) goes to the app-wide toaster, over whatever is on screen.
    fun reportError(message: StringResource, inSheet: Boolean = viewModel.state.value.dialog != null) {
        scope.launch {
            val text = getString(message)
            if (inSheet) sheetToastState.show(text, MetoToastKind.Error) else toaster.show(text, MetoToastKind.Error)
        }
    }
    val groupPhotoPicker = rememberFilePickerLauncher(
        type = FileKitType.Image,
        mode = FileKitMode.Single,
    ) { selected ->
        selected?.let { platformFile ->
            scope.launch {
                platformFile.toGroupPhotoFileOrNull(onError = { reportError(it) })
                    ?.let { photo -> viewModel.onAction(GroupsAction.GroupPhotoSelected(photo)) }
            }
        }
    }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is GroupsEffect.OpenChat -> onOpenChat(effect.conversationId)
            is GroupsEffect.ShowGroupError -> reportError(effect.error.message())
            is GroupsEffect.ShowFriendError -> reportError(effect.error.groupsMessage())
            is GroupsEffect.ShowMuteError -> reportError(effect.error.muteMessage())
            GroupsEffect.ShowGroupPhotoNotUploaded ->
                reportError(Res.string.groups_error_create_photo, inSheet = false)
        }
    }

    GroupsScreen(
        state = state,
        toastState = sheetToastState,
        onOpenChat = onOpenChat,
        onAction = viewModel::onAction,
        onPickGroupPhoto = { groupPhotoPicker.launch() },
    )
}

/**
 * The Groups tab: offline-first group list and entry points for chat and group management.
 *
 * @param toastState The feedback of the open sheet, drawn inside it (a modal sheet covers the
 * screen; a toast drawn here would not be seen).
 */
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
        }
    }

    when (val dialog = state.dialog) {
        is GroupDialogUi.Create -> CreateGroupSheet(dialog, toastState, onAction, onPickGroupPhoto)
        is GroupDialogUi.Manage -> GroupSettingsSheet(dialog, toastState, onAction, onPickGroupPhoto)
        null -> Unit
    }
}

/** The picked photo, copied for upload; or `null` after [onError] has been told why it cannot be used. */
private suspend fun PlatformFile.toGroupPhotoFileOrNull(onError: (StringResource) -> Unit): LocalFile? {
    val sourceSize = runCatching { size() }.getOrDefault(-1L)
    if (sourceSize > MAX_GROUP_PHOTO_SOURCE_BYTES) {
        onError(Res.string.groups_error_photo_too_large)
        return null
    }
    return try {
        toGroupPhotoFile()
    } catch (exception: CancellationException) {
        throw exception
    } catch (exception: Exception) {
        if (exception is GroupPhotoTooLargeException) {
            onError(Res.string.groups_error_photo_too_large)
        } else {
            Logger.withTag("GroupsScreen").w(exception) { "Copying a selected group photo failed" }
            onError(Res.string.groups_error_invalid_photo)
        }
        null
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
