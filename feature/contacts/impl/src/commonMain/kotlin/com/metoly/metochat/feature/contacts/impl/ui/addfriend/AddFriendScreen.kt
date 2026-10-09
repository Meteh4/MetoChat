package com.metoly.metochat.feature.contacts.impl.ui.addfriend

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.UsernameValidator
import com.metoly.metochat.core.model.validation.UsernameValidationError
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_clear
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_search
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_error_nickname_blank
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_error_nickname_invalid
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_field_nickname
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_empty
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_now_friends
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_request_rejected
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_request_sent
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_title
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.component.FoundUserItem
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.component.IncomingRequestItem
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.message.message
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val PLACEHOLDER_COUNT = 3
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_REQUEST = "request"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"

/** "@" plus the longest valid username. */
private val NicknameInputTransformation: InputTransformation = InputTransformation.maxLength(UsernameValidator.MAX_LENGTH + 1)

@Composable
internal fun AddFriendDestination(viewModel: AddFriendViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nicknameState = rememberTextFieldState()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    OnTextEdited(nicknameState) { viewModel.onAction(AddFriendAction.NicknameEdited) }
    ObserveAsEvents(viewModel.effects) { effect ->
        scope.launch {
            when (effect) {
                is AddFriendEffect.RequestSent ->
                    toastState.show(getString(Res.string.add_friend_message_request_sent, effect.nickname), MetoToastKind.Success)
                is AddFriendEffect.NowFriends ->
                    toastState.show(getString(Res.string.add_friend_message_now_friends, effect.nickname), MetoToastKind.Success)
                AddFriendEffect.RequestRejected -> toastState.show(getString(Res.string.add_friend_message_request_rejected))
                is AddFriendEffect.ShowError -> toastState.show(getString(effect.error.message()), MetoToastKind.Error)
            }
        }
    }

    AddFriendScreen(
        state = state,
        nicknameState = nicknameState,
        toastState = toastState,
        onAction = viewModel::onAction,
    )
}

/** Bottom sheet: search users by nickname, send friend requests and answer incoming ones. */
@Composable
internal fun AddFriendScreen(
    state: AddFriendUiState,
    nicknameState: TextFieldState,
    toastState: MetoToastState,
    onAction: (AddFriendAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    ContactsSheetLayout(
        title = stringResource(Res.string.add_friend_title),
        toastState = toastState,
        modifier = modifier,
    ) {
        Spacer(Modifier.height(MetoSpacing.lg))
        UserSearchSection(
            search = state.search,
            nicknameState = nicknameState,
            onAction = onAction,
        )
        Spacer(Modifier.height(MetoSpacing.xl))
        IncomingRequestsSection(incomingRequests = state.incomingRequests, onAction = onAction)
    }
}

@Composable
private fun UserSearchSection(
    search: UserSearchUiState,
    nicknameState: TextFieldState,
    onAction: (AddFriendAction) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val submitSearch = {
        // The result shows under the field, where the keyboard would cover it.
        keyboard?.hide()
        onAction(AddFriendAction.SearchClicked(nicknameState.text.toString()))
    }

    MetoTextField(
        state = nicknameState,
        label = stringResource(Res.string.add_friend_field_nickname),
        errorText = search.nicknameError?.let { stringResource(it.message()) },
        leadingIcon = MetoIcons.Person,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Search,
        ),
        onKeyboardAction = { submitSearch() },
        inputTransformation = NicknameInputTransformation,
        trailingIcon = { ClearTextButton(nicknameState) },
    )
    Spacer(Modifier.height(MetoSpacing.sm))
    MetoPrimaryButton(
        text = stringResource(Res.string.add_friend_action_search),
        onClick = submitSearch,
        loading = search.isSearching,
        modifier = Modifier.fillMaxWidth(),
    )
    // The outgoing content keeps the previous user, so a replaced or cleared result animates out intact.
    AnimatedContent(
        targetState = search.foundUser,
        contentKey = { it?.user?.id },
        transitionSpec = { (fadeIn() + expandVertically()) togetherWith (fadeOut() + shrinkVertically()) },
        label = "FoundUser",
    ) { foundUser ->
        if (foundUser != null) {
            FoundUserItem(
                foundUser = foundUser,
                onSendRequestClick = { onAction(AddFriendAction.SendRequestClicked) },
                modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.md),
            )
        } else {
            Spacer(Modifier.fillMaxWidth())
        }
    }
}

/** Cancel button that pops in while the field has text. */
@Composable
private fun ClearTextButton(state: TextFieldState) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    AnimatedVisibility(
        visible = hasText,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
    ) {
        IconButton(onClick = { state.clearText() }) {
            Icon(
                painter = painterResource(MetoIcons.Cancel),
                contentDescription = stringResource(Res.string.add_friend_action_clear),
            )
        }
    }
}

@Composable
private fun ColumnScope.IncomingRequestsSection(
    incomingRequests: IncomingRequestsUiState,
    onAction: (AddFriendAction) -> Unit,
) {
    Text(
        text = stringResource(Res.string.add_friend_incoming_title),
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(MetoSpacing.sm))
    if (!incomingRequests.isLoading && incomingRequests.requests.isEmpty()) {
        Text(
            text = stringResource(Res.string.add_friend_incoming_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val listState = rememberLazyListState()
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = incomingRequests.canLoadMore && !incomingRequests.isLoading,
        status = incomingRequests.loadMoreStatus,
        onLoadMore = { onAction(AddFriendAction.LoadMoreRequests) },
    )
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(bottom = MetoSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (incomingRequests.isLoading) {
            items(count = PLACEHOLDER_COUNT, contentType = { CONTENT_TYPE_PLACEHOLDER }) {
                UserListItemPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )
            }
        } else {
            items(
                items = incomingRequests.requests,
                key = { it.id },
                contentType = { CONTENT_TYPE_REQUEST },
            ) { request ->
                IncomingRequestItem(
                    request = request,
                    onRespond = { accept -> onAction(AddFriendAction.RespondClicked(request.id, accept)) },
                    modifier = Modifier.fillMaxWidth().animateItem(),
                )
            }
            if (incomingRequests.loadMoreStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = incomingRequests.loadMoreStatus,
                        onRetry = { onAction(AddFriendAction.RetryLoadMoreRequests) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

private fun UsernameValidationError.message(): StringResource = when (this) {
    UsernameValidationError.Blank -> Res.string.add_friend_error_nickname_blank
    UsernameValidationError.Invalid -> Res.string.add_friend_error_nickname_invalid
}
