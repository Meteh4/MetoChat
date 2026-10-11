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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_load_more
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_search
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_error_nickname_blank
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_error_nickname_invalid
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_field_nickname
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_empty
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_empty_hint
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_now_friends
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_request_rejected
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_message_request_sent
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_search_hint
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_search_section_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_subtitle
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
private val NicknameInputTransformation: InputTransformation =
    InputTransformation.maxLength(UsernameValidator.MAX_LENGTH + 1)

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
                    toastState.show(
                        getString(Res.string.add_friend_message_request_sent, effect.nickname),
                        MetoToastKind.Success,
                    )
                is AddFriendEffect.NowFriends ->
                    toastState.show(
                        getString(Res.string.add_friend_message_now_friends, effect.nickname),
                        MetoToastKind.Success,
                    )
                AddFriendEffect.RequestRejected ->
                    toastState.show(getString(Res.string.add_friend_message_request_rejected))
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

/** Bottom sheet: find users by username, send friend requests and answer incoming ones. */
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
        subtitle = stringResource(Res.string.add_friend_subtitle),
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
    val motion = MaterialTheme.motionScheme
    val normalizedQuery by remember(nicknameState) {
        derivedStateOf { UsernameValidator.normalize(nicknameState.text.toString()) }
    }
    val foundUser = search.foundUser?.takeIf { user ->
        !search.isSearching && UsernameValidator.normalize(user.user.nickname) == normalizedQuery
    }
    val submitSearch = {
        // The result shows under the field, where the keyboard would cover it.
        keyboard?.hide()
        onAction(AddFriendAction.SearchClicked(nicknameState.text.toString()))
    }

    Text(
        text = stringResource(Res.string.add_friend_search_section_title),
        style = MaterialTheme.typography.titleSmall,
    )
    Spacer(Modifier.height(MetoSpacing.sm))
    MetoTextField(
        state = nicknameState,
        label = stringResource(Res.string.add_friend_field_nickname),
        supportingText = stringResource(Res.string.add_friend_search_hint),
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
    AnimatedContent(
        targetState = foundUser,
        contentKey = { it?.user?.id },
        transitionSpec = {
            (fadeIn(motion.fastEffectsSpec()) + expandVertically(motion.fastSpatialSpec())) togetherWith
                (fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.fastSpatialSpec()))
        },
        label = "addFriendSearchResult",
    ) { result ->
        if (result != null) {
            FoundUserItem(
                foundUser = result,
                sendEnabled = !search.isSearching &&
                    normalizedQuery == UsernameValidator.normalize(result.user.nickname),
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
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = hasText,
        enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
        exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.add_friend_incoming_title),
            style = MaterialTheme.typography.titleSmall,
        )
        if (!incomingRequests.isLoading) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = incomingRequests.requests.size.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
                )
            }
        }
    }
    Spacer(Modifier.height(MetoSpacing.sm))
    if (!incomingRequests.isLoading && incomingRequests.requests.isEmpty()) {
        EmptyIncomingRequests(
            loadMoreStatus = incomingRequests.loadMoreStatus,
            canLoadMore = incomingRequests.canLoadMore,
            onLoadMore = { onAction(AddFriendAction.LoadMoreRequests) },
            onRetry = { onAction(AddFriendAction.RetryLoadMoreRequests) },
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
            items(
                count = PLACEHOLDER_COUNT,
                key = { index -> "incoming_placeholder_$index" },
                contentType = { CONTENT_TYPE_PLACEHOLDER },
            ) {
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

@Composable
private fun ColumnScope.EmptyIncomingRequests(
    loadMoreStatus: LoadMoreStatus,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = MetoSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Box(modifier = Modifier.size(MetoSpacing.xxxl), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(MetoIcons.PersonAdd),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(MetoSpacing.xl),
                )
            }
        }
        Text(
            text = stringResource(Res.string.add_friend_incoming_empty),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(Res.string.add_friend_incoming_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (loadMoreStatus != LoadMoreStatus.Idle) {
            LoadMoreFooter(status = loadMoreStatus, onRetry = onRetry)
        } else if (canLoadMore) {
            TextButton(onClick = onLoadMore) {
                Text(stringResource(Res.string.add_friend_action_load_more))
            }
        }
    }
}

private fun UsernameValidationError.message(): StringResource = when (this) {
    UsernameValidationError.Blank -> Res.string.add_friend_error_nickname_blank
    UsernameValidationError.Invalid -> Res.string.add_friend_error_nickname_invalid
}
