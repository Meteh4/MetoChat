@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.LocalMetoToaster
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberMetoKeyboardDismissOnScroll
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.keyboard.hasSystemKeyboardDismissal
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_error_create_photo
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun GroupsDestination(
    onOpenChat: (conversationId: String) -> Unit,
    onOpenContact: (userId: String) -> Unit,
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
    val pickGroupPhoto = rememberGroupPhotoPicker(
        onPicked = { photo -> viewModel.onAction(GroupsAction.GroupPhotoSelected(photo)) },
        onError = { reportError(it) },
    )

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is GroupsEffect.OpenChat -> onOpenChat(effect.conversationId)
            is GroupsEffect.OpenContact -> onOpenContact(effect.userId)
            // The tab's list drops the group by itself.
            is GroupsEffect.LeftGroup -> Unit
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
        onPickGroupPhoto = pickGroupPhoto,
    )
}

/**
 * The Groups tab: offline-first group list and entry points for chat and group management.
 *
 * @param toastState The feedback of the open sheet, drawn inside it (a modal sheet covers the
 * screen; a toast drawn here would not be seen).
 */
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
    val searchField = rememberTextFieldState()
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Whether the search field holds focus, so a scroll of the groups can put the keyboard away
    // (ADR 0061) — reading the list is what the keyboard was covering.
    var isSearchFocused by remember { mutableStateOf(false) }
    val dismissKeyboardOnScroll = rememberMetoKeyboardDismissOnScroll(
        isKeyboardUp = isSearchFocused && !hasSystemKeyboardDismissal,
    ) {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    val showWelcomeEmpty = state.isWelcomeEmpty
    Scaffold(
        modifier = modifier,
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Top,
        ),
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)) {
            OfflineBanner(isOffline = state.isOffline)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                var topBarHeight by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current
                val layoutDirection = LocalLayoutDirection.current
                val contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection) + MetoSpacing.lg,
                    top = with(density) { topBarHeight.toDp() } + MetoSpacing.sm,
                    end = innerPadding.calculateEndPadding(layoutDirection) + MetoSpacing.lg,
                    bottom = bottomBarInset + MetoSpacing.lg,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(dismissKeyboardOnScroll)
                        .metoBackdropSource(backdrop),
                ) {
                    GroupList(
                        state = state,
                        contentPadding = contentPadding,
                        onOpenChat = onOpenChat,
                        onAction = onAction,
                    )
                }
                CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                    GroupsSearchChrome(
                        isSearching = state.isSearchOpen,
                        field = searchField,
                        focusRequester = searchFocus,
                        onOpen = { onAction(GroupsAction.OpenSearch) },
                        onClose = { searchField.clearText(); onAction(GroupsAction.CloseSearch) },
                        onQuery = { onAction(GroupsAction.SearchQueryChanged(it)) },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .onSizeChanged { topBarHeight = it.height }
                            .onFocusChanged { isSearchFocused = it.isFocused },
                    )
                    // The welcome has its own full-size action; one create affordance is enough.
                    if (!showWelcomeEmpty) MetoGlassFab(
                        onClick = { onAction(GroupsAction.CreateClicked) },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = MetoSpacing.lg, bottom = bottomBarInset + MetoSpacing.lg),
                        shape = CircleShape,
                        size = MetoSpacing.floatingActionButtonSize,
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
    }

    when (val dialog = state.dialog) {
        is GroupDialogUi.Create -> CreateGroupSheet(dialog, toastState, onAction, onPickGroupPhoto)
        is GroupDialogUi.Manage -> GroupSettingsSheet(dialog, toastState, onAction, onPickGroupPhoto)
        null -> Unit
    }
}
