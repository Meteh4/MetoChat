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
import androidx.compose.material3.IconButton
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
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_section_friends
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_section_results
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSectionHeader
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.message.message
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
 * The sheet that starts a direct chat, in the group sheets' language: the search box, a tile that
 * leads to adding a friend, the caption with the count, the friends as radio tiles (the chosen one
 * lit) and the primary button at the bottom, which names the friend it will open the chat with.
 * Without any friends the sheet says so and the button leads to adding one instead.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun CreateChatScreen(
    state: CreateChatUiState,
    toastState: MetoToastState,
    onAction: (CreateChatAction) -> Unit,
    onAddFriend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val searchState = rememberTextFieldState()
    val selectedFriend = state.friends.firstOrNull { it.contact.id == state.selectedFriendId }
    val hasNoFriends = !state.isLoading && !state.hasFriends
    val listState = rememberLazyListState()
    val keyboardController = LocalSoftwareKeyboardController.current

    // The keystrokes stay in the text field (R-PERF-10): the ViewModel hears one query per pause,
    // and that query is what the server searches for.
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .map(MetoUserSearch::normalize)
            .distinctUntilChanged()
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS)
            .collect { query -> onAction(CreateChatAction.SearchQueryChanged(query)) }
    }
    LaunchedEffect(state.searchQuery) {
        listState.scrollToItem(0)
    }

    ContactsSheetLayout(
        title = stringResource(Res.string.create_chat_title),
        subtitle = stringResource(Res.string.create_chat_subtitle),
        toastState = toastState,
        modifier = modifier,
    ) {
        // The device knowing friends is what keeps the search box: a search without matches must not
        // take away the way to change or clear the query.
        if (state.isLoading || state.hasFriends) {
            CreateChatSearchField(state = searchState, onSearch = { keyboardController?.hide() })
            CreateChatListHeader(state = state, onAddFriend = onAddFriend)
        }
        CreateChatContent(
            state = state,
            listState = listState,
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
    MetoPrimaryButton(
        text = text,
        onClick = onClick,
        enabled = hasNoFriends || state.canCreate,
        loading = state.isCreating,
        modifier = Modifier.padding(bottom = MetoSpacing.lg),
    )
}

/** Over the friends: the tile that leads to adding one, and the caption with how many are listed. */
@Composable
private fun CreateChatListHeader(state: CreateChatUiState, onAddFriend: () -> Unit) {
    MetoDisclosureRow(
        title = stringResource(Res.string.create_chat_action_add_friend),
        onClick = onAddFriend,
        icon = MetoIcons.PersonAdd,
        tint = MetoSettingColors.Members,
        supportingText = stringResource(Res.string.create_chat_add_friend_hint),
        enabled = !state.isCreating,
    )
    ContactsSectionHeader(
        title = stringResource(
            if (state.searchQuery.isBlank()) Res.string.create_chat_section_friends
            else Res.string.create_chat_section_results,
        ),
        count = state.friends.size.takeUnless { state.isLoading },
    )
}

@Composable
private fun CreateChatSearchField(state: TextFieldState, onSearch: () -> Unit) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val motion = MaterialTheme.motionScheme
    MetoTextField(
        state = state,
        label = stringResource(Res.string.create_chat_search),
        leadingIcon = MetoIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearch() },
        trailingIcon = {
            AnimatedVisibility(
                visible = hasText,
                enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
            ) {
                IconButton(onClick = { state.clearText() }) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.create_chat_search_clear),
                    )
                }
            }
        },
    )
}
