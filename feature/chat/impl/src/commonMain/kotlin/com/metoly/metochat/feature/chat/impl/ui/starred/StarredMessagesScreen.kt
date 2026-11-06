@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.core.ui.clipboard.showsSystemCopyConfirmation
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.designsystem.keyboard.dismissKeyboardOnDrag
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_copied
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.chat_search_clear
import com.metoly.metochat.feature.chat.impl.resources.chat_search_close
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_clear_filters
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_count
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_empty_title
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_load_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_search_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_search_empty_title
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_search_open
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_search_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_title
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_unstarred
import kotlin.time.Instant
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private val PillMinHeight = 48.dp
private val TopIconSize = 20.dp
private val ClearIconSize = 18.dp
private const val PrefetchDistance = 3

/** Loads the view model and shows the starred messages; tapping one jumps to it in its conversation. */
@Composable
internal fun StarredMessagesDestination(
    onBack: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    viewModel: StarredMessagesViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is StarredMessagesEffect.OpenConversation -> onOpenConversation(effect.conversationId)
            StarredMessagesEffect.MessageUnstarred -> scope.launch {
                toastState.show(getString(Res.string.chat_starred_unstarred), MetoToastKind.Success)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        StarredMessagesScreen(
            state = state,
            onAction = viewModel::onAction,
            onBack = onBack,
            onOpenConversation = onOpenConversation,
            onCopyText = { text ->
                scope.launch {
                    clipboard.setClipEntry(plainTextClipEntry(text))
                    if (showsSystemCopyConfirmation) {
                        haptics.success()
                    } else {
                        toastState.show(getString(Res.string.chat_copied), MetoToastKind.Success)
                    }
                }
            },
        )
        MetoToastHost(
            state = toastState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        )
    }
}

@Composable
internal fun StarredMessagesScreen(
    state: StarredMessagesUi,
    onAction: (StarredMessagesAction) -> Unit,
    onBack: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    modifier: Modifier = Modifier,
    onCopyText: ((String) -> Unit)? = null,
) {
    val backdrop = rememberMetoBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val topBarInset = remember(density) { { with(density) { topBarHeight.toDp() } } }

    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
                when {
                    state.items.isNotEmpty() -> StarredList(
                        state = state,
                        topInset = topBarInset,
                        onAction = onAction,
                        onOpenConversation = onOpenConversation,
                        onCopyText = onCopyText,
                    )
                    state.isLoading -> MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                    state.hasFailed -> ChatHeroState(
                        icon = MetoIcons.Error,
                        title = stringResource(Res.string.chat_starred_load_failed),
                        actionLabel = stringResource(Res.string.chat_starred_retry),
                        onAction = { onAction(StarredMessagesAction.Retry) },
                        modifier = Modifier.align(Alignment.Center),
                    )
                    state.hasActiveFilter && state.totalCount > 0 -> ChatHeroState(
                        icon = MetoIcons.Search,
                        title = stringResource(Res.string.chat_starred_search_empty_title),
                        subtitle = stringResource(Res.string.chat_starred_search_empty),
                        actionLabel = stringResource(Res.string.chat_starred_clear_filters),
                        onAction = { onAction(StarredMessagesAction.ClearFilters) },
                        modifier = Modifier.align(Alignment.Center),
                    )
                    else -> ChatHeroState(
                        icon = MetoIcons.Star,
                        title = stringResource(Res.string.chat_starred_empty_title),
                        subtitle = stringResource(Res.string.chat_starred_empty),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .onSizeChanged { size -> topBarHeight = size.height },
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                ) {
                    StarredTopBar(
                        state = state,
                        onBack = onBack,
                        onAction = onAction,
                    )
                    if (state.totalCount > 0) {
                        StarredFilterRow(
                            selected = state.filter,
                            onSelect = { onAction(StarredMessagesAction.FilterSelected(it)) },
                            modifier = Modifier.padding(bottom = MetoSpacing.xs),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StarredTopBar(
    state: StarredMessagesUi,
    onBack: () -> Unit,
    onAction: (StarredMessagesAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val searchFieldState = rememberTextFieldState(initialText = state.query)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()

    LaunchedEffect(state.isSearchOpen) {
        if (state.isSearchOpen) {
            focusRequester.requestFocus()
        } else {
            searchFieldState.clearText()
        }
    }
    LaunchedEffect(state.query) {
        if (state.query.isEmpty() && searchFieldState.text.isNotEmpty()) {
            searchFieldState.clearText()
        }
    }
    LaunchedEffect(searchFieldState) {
        snapshotFlow { searchFieldState.text.toString() }
            .distinctUntilChanged()
            .collect { text -> onAction(StarredMessagesAction.QueryChanged(text)) }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onBack, tint = MetoGlassDefaults.chromeTint) {
            Icon(
                painter = painterResource(MetoIcons.ArrowBack),
                contentDescription = stringResource(Res.string.chat_navigate_back),
            )
        }
        Box(modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.sm)) {
            MetoGlassSurface(shape = CircleShape, tint = MetoGlassDefaults.chromeTint, fullyBlurred = true) {
                if (state.isSearchOpen) {
                    StarredSearchInput(
                        fieldState = searchFieldState,
                        focusRequester = focusRequester,
                        onDone = { dismissKeyboard() },
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .heightIn(min = PillMinHeight)
                            .padding(horizontal = MetoSpacing.lg),
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(MetoIcons.Star),
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(TopIconSize),
                        )
                        Column {
                            Text(
                                text = stringResource(Res.string.chat_starred_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.totalCount > 0) {
                                Text(
                                    text = pluralStringResource(
                                        Res.plurals.chat_starred_count,
                                        state.items.size,
                                        state.items.size,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (state.totalCount > 0 || state.isSearchOpen) {
            MetoGlassIconButton(
                onClick = { onAction(StarredMessagesAction.ToggleSearch) },
                tint = MetoGlassDefaults.chromeTint,
            ) {
                Icon(
                    painter = painterResource(if (state.isSearchOpen) MetoIcons.Close else MetoIcons.Search),
                    contentDescription = stringResource(
                        if (state.isSearchOpen) Res.string.chat_search_close else Res.string.chat_starred_search_open,
                    ),
                )
            }
        }
    }
}

@Composable
private fun StarredSearchInput(
    fieldState: androidx.compose.foundation.text.input.TextFieldState,
    focusRequester: FocusRequester,
    onDone: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isEmpty by remember(fieldState) { derivedStateOf { fieldState.text.isEmpty() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PillMinHeight)
            .padding(start = MetoSpacing.md, end = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(MetoIcons.Search),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(TopIconSize),
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (isEmpty) {
                Text(
                    text = stringResource(Res.string.chat_starred_search_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                state = fieldState,
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { onDone() },
            )
        }
        if (!isEmpty) {
            IconButton(onClick = { fieldState.clearText() }) {
                Icon(
                    painter = painterResource(MetoIcons.Cancel),
                    contentDescription = stringResource(Res.string.chat_search_clear),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(ClearIconSize),
                )
            }
        }
    }
}

@Composable
private fun StarredList(
    state: StarredMessagesUi,
    topInset: () -> Dp,
    onAction: (StarredMessagesAction) -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    onCopyText: ((String) -> Unit)?,
) {
    val listState = rememberLazyListState()
    val contentPadding = remember(topInset) { StarredListPadding(topInset) }
    val nearEnd by remember(state.items.size) {
        derivedStateOf {
            (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.items.size - PrefetchDistance
        }
    }
    LaunchedEffect(nearEnd, state.canLoadMore, state.isLoading, state.hasFailed) {
        if (nearEnd && state.canLoadMore && !state.isLoading && !state.hasFailed) {
            onAction(StarredMessagesAction.LoadMore)
        }
    }
    // Dragging the stars puts the search keyboard away (iOS, the platform's own gesture).
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().dismissKeyboardOnDrag(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        items(state.items, key = { it.messageId }, contentType = { "starred_message" }) { item ->
            StarredMessageCard(
                item = item,
                query = state.query,
                onClick = {
                    onAction(StarredMessagesAction.OpenMessage(item.conversationId, item.messageId))
                    onOpenConversation(item.conversationId)
                },
                onUnstar = { onAction(StarredMessagesAction.Unstar(item.messageId)) },
                onCopy = onCopyText,
                modifier = Modifier.animateItem(),
            )
        }
        if (state.hasFailed) {
            item(key = "starred_retry") {
                Box(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.sm), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { onAction(StarredMessagesAction.Retry) }) {
                        Text(stringResource(Res.string.chat_starred_retry))
                    }
                }
            }
        } else if (state.isLoading) {
            item(key = "starred_loading") {
                Box(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(MetoSpacing.lg), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@Composable
internal fun ChatHeroState(
    icon: DrawableResource,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.padding(horizontal = MetoSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
    ) {
        Surface(shape = CircleShape, color = colors.secondaryContainer) {
            Box(modifier = Modifier.size(MetoSpacing.xxxl), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = colors.onSecondaryContainer,
                    modifier = Modifier.size(MetoSpacing.xl),
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            MetoSecondaryButton(
                text = actionLabel,
                onClick = onAction,
                modifier = Modifier.padding(top = MetoSpacing.xs),
            )
        }
    }
}

/** Local date and time, e.g. "2026-10-10 14:05". */
internal fun formatSentAt(sentAt: Instant): String {
    val local = sentAt.toLocalDateTime(TimeZone.currentSystemDefault())
    return "${local.date} ${local.hour.toString().padStart(2, '0')}:${local.minute.toString().padStart(2, '0')}"
}

@Stable
@Suppress("unused") // PaddingValues contract requires layoutDirection.
private class StarredListPadding(private val topInset: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateTopPadding(): Dp = MetoSpacing.sm + topInset()
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateBottomPadding(): Dp = MetoSpacing.xl
}
