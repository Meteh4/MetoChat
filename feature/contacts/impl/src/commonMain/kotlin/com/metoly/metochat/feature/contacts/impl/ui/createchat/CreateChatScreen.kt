package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoDisclosureRow
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.MetoToastType
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.CollectWithLifecycle
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.core.ui.user.OnUserSearchQuery
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.contacts_add_friend_title
import com.metoly.metochat.feature.contacts.impl.resources.contacts_clear_search
import com.metoly.metochat.feature.contacts.impl.resources.contacts_create_chat_action
import com.metoly.metochat.feature.contacts.impl.resources.contacts_create_chat_action_with
import com.metoly.metochat.feature.contacts.impl.resources.contacts_create_chat_add_friend_supporting
import com.metoly.metochat.feature.contacts.impl.resources.contacts_search_placeholder
import com.metoly.metochat.feature.contacts.impl.resources.contacts_section_friends
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSectionHeader
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.error.messageRes
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun CreateChatDestination(
    onChatCreated: (conversationId: String) -> Unit,
    onAddFriendClick: () -> Unit,
    viewModel: CreateChatViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()

    CollectWithLifecycle(viewModel.effects) { effect ->
        when (effect) {
            is CreateChatEffect.ChatCreated -> onChatCreated(effect.conversationId)
            is CreateChatEffect.ShowFriendsError -> toastState.showToast(
                message = getString(effect.error.messageRes()),
                type = MetoToastType.Error,
            )
            is CreateChatEffect.ShowCreateError -> toastState.showToast(
                message = getString(effect.error.messageRes()),
                type = MetoToastType.Error,
            )
        }
    }

    CreateChatScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onAddFriendClick = onAddFriendClick,
    )
}

@Composable
internal fun CreateChatScreen(
    state: CreateChatUiState,
    toastState: MetoToastState,
    onAction: (CreateChatAction) -> Unit,
    onAddFriendClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val searchFieldState = rememberTextFieldState()
    val listState = rememberLazyListState()
    OnUserSearchQuery(searchFieldState) { query ->
        onAction(CreateChatAction.SearchQueryChanged(query))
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
            searchFieldState = searchFieldState,
            onAction = onAction,
            onAddFriendClick = onAddFriendClick,
            modifier = Modifier.weight(1f),
        )
        CreateChatPrimaryButton(
            state = state,
            onClick = { onAction(CreateChatAction.CreateClicked) },
        )
    }
}

@Composable
internal fun CreateChatPrimaryButton(
    state: CreateChatUiState,
    onClick: () -> Unit,
) {
    val selectedFriend = state.selectedFriend
        ?: state.friends.firstOrNull { it.contact.id == state.selectedFriendId }
    val actionText = if (selectedFriend != null) {
        stringResource(Res.string.contacts_create_chat_action_with, selectedFriend.contact.displayName)
    } else {
        stringResource(Res.string.contacts_create_chat_action)
    }

    MetoPrimaryButton(
        text = actionText,
        onClick = onClick,
        enabled = state.canCreate,
        loading = state.isCreating,
        modifier = Modifier.padding(bottom = MetoSpacing.lg),
    )
}

@Composable
internal fun CreateChatListHeader(
    state: CreateChatUiState,
    onAddFriendClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.md)) {
        if (state.searchQuery.isBlank()) {
            MetoDisclosureRow(
                title = stringResource(Res.string.contacts_add_friend_title),
                onClick = onAddFriendClick,
                leadingIcon = MetoIcons.PersonAdd,
                supportingText = stringResource(Res.string.contacts_create_chat_add_friend_supporting),
                enabled = !state.isCreating,
            )
        }
        ContactsSectionHeader(
            title = stringResource(Res.string.contacts_section_friends),
            count = state.friends.size.takeIf { !state.canLoadMore },
        )
    }
}

@Composable
internal fun CreateChatSearchField(
    state: TextFieldState,
    enabled: Boolean,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val hasText = state.text.isNotEmpty()
    MetoTextField(
        state = state,
        label = stringResource(Res.string.contacts_search_placeholder),
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        leadingIcon = MetoIcons.Search,
        trailingIcon = if (hasText) {
            {
                IconButton(
                    onClick = { state.setTextAndPlaceCursorAtEnd("") },
                    enabled = enabled,
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Close),
                        contentDescription = stringResource(Res.string.contacts_clear_search),
                    )
                }
            }
        } else {
            null
        },
        keyboardOptions = SearchKeyboardOptions,
        onKeyboardAction = { keyboard?.hide() },
        inputTransformation = MetoUserSearch.InputTransformation,
    )
}

private val SearchKeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Text,
    imeAction = ImeAction.Search,
)
