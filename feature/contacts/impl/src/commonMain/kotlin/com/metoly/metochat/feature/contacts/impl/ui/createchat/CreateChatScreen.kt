@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoDisclosureRow
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_add_friend
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_create_with
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_select_friend
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_add_friend_hint
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_search
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_search_clear
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.message.message
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun CreateChatDestination(
    onChatCreated: (conversationId: String) -> Unit,
    onAddFriend: () -> Unit,
    viewModel: CreateChatViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            // Straight into the new (or existing) chat: what the user picked a friend for.
            is CreateChatEffect.ChatCreated -> onChatCreated(effect.conversationId)
            is CreateChatEffect.ShowFriendsError ->
                scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
            is CreateChatEffect.ShowCreateError ->
                scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
        }
    }

    CreateChatScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onAddFriend = onAddFriend,
    )
}

/**
 * A direct-chat sheet in Add friend's language: an icon-led introduction, a glass search card,
 * sectioned friend tiles, and a distinct glass footer for the chosen person's action. The list
 * scrolls independently so the action stays reachable while the keyboard is shown.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun CreateChatScreen(
    state: CreateChatUiState,
    toastState: MetoToastState,
    onAction: (CreateChatAction) -> Unit,
    onAddFriend: () -> Unit,
    modifier: Modifier = Modifier,
    searchState: TextFieldState = rememberTextFieldState(),
) {
    val selectedFriend = state.selectedFriend
        ?: state.friends.firstOrNull { it.contact.id == state.selectedFriendId }
    val hasNoFriends = !state.isLoading && !state.hasFriends
    val listState = rememberLazyListState()
    val keyboardController = LocalSoftwareKeyboardController.current

    // The keystrokes stay in the text field (R-PERF-10): the ViewModel hears one query per pause,
    // and that query is what the server searches for.
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .map(MetoUserSearch::normalize)
            .distinctUntilChanged()
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS.milliseconds)
            .collect { query -> onAction(CreateChatAction.SearchQueryChanged(query)) }
    }
    LaunchedEffect(state.searchQuery) {
        listState.scrollToItem(0)
    }

    ContactsSheetLayout(
        toastState = toastState,
        modifier = modifier,
    ) {
        CreateChatContent(
            state = state,
            listState = listState,
            searchState = searchState,
            onSearch = { keyboardController?.hide() },
            onAddFriend = onAddFriend,
            onAction = onAction,
            onClearSearch = { searchState.clearText() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        CreateChatPrimaryButton(
            state = state,
            selectedFriend = selectedFriend,
            hasNoFriends = hasNoFriends,
            onAction = onAction,
            onAddFriend = onAddFriend,
        )
    }
}

/**
 * The one button at the bottom: it names the friend the chat will open with, asks for one while
 * none is chosen, and leads to adding a friend while there is nobody to choose from.
 */
@Composable
private fun CreateChatPrimaryButton(
    state: CreateChatUiState,
    selectedFriend: FriendOptionUi?,
    hasNoFriends: Boolean,
    onAction: (CreateChatAction) -> Unit,
    onAddFriend: () -> Unit,
) {
    val text = when {
        hasNoFriends -> stringResource(Res.string.create_chat_action_add_friend)
        selectedFriend == null -> stringResource(Res.string.create_chat_action_select_friend)
        else -> stringResource(
            Res.string.create_chat_action_create_with,
            selectedFriend.contact.displayName.substringBefore(' '),
        )
    }
    val onClick: () -> Unit = if (hasNoFriends) onAddFriend else { { onAction(CreateChatAction.CreateClicked) } }
    MetoGlassSurface(modifier = Modifier.fillMaxWidth().padding(bottom = MetoSpacing.lg)) {
        MetoPrimaryButton(
            text = text,
            onClick = onClick,
            enabled = hasNoFriends || state.canCreate,
            loading = state.isCreating,
            modifier = Modifier.padding(MetoSpacing.md),
        )
    }
}

/** The same standalone glass action tile used by the rest of the contacts sheets. */
@Composable
internal fun CreateChatAddFriendRow(isCreating: Boolean, onAddFriend: () -> Unit) {
    MetoDisclosureRow(
        title = stringResource(Res.string.create_chat_action_add_friend),
        onClick = onAddFriend,
        icon = MetoIcons.PersonAdd,
        tint = MetoSettingColors.Members,
        supportingText = stringResource(Res.string.create_chat_add_friend_hint),
        enabled = !isCreating,
    )
}

@Composable
internal fun CreateChatSearchField(state: TextFieldState, onSearch: () -> Unit, modifier: Modifier = Modifier) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val motion = MaterialTheme.motionScheme
    MetoTextField(
        state = state,
        label = stringResource(Res.string.create_chat_search),
        modifier = modifier,
        leadingIcon = MetoIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearch() },
        trailingIcon = {
            AnimatedVisibility(
                visible = hasText,
                enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
            ) {
                MetoGlassIconButton(onClick = { state.clearText() }, size = MetoSpacing.xxl) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.create_chat_search_clear),
                    )
                }
            }
        },
    )
}
