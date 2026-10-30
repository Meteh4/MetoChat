@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoFilterChip
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_action_add_friend
import com.metoly.metochat.feature.conversations.impl.resources.conversations_filter_all
import com.metoly.metochat.feature.conversations.impl.resources.conversations_filter_archived
import com.metoly.metochat.feature.conversations.impl.resources.conversations_filter_archived_unread
import com.metoly.metochat.feature.conversations.impl.resources.conversations_filter_muted
import com.metoly.metochat.feature.conversations.impl.resources.conversations_filter_unread
import com.metoly.metochat.feature.conversations.impl.resources.conversations_search_clear
import com.metoly.metochat.feature.conversations.impl.resources.conversations_search_close
import com.metoly.metochat.feature.conversations.impl.resources.conversations_search_open
import com.metoly.metochat.feature.conversations.impl.resources.conversations_search_placeholder
import com.metoly.metochat.feature.conversations.impl.resources.conversations_title
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val SearchIconSize = 20.dp
private val ClearIconSize = 18.dp

/**
 * The floating glass chrome at the top of the Chats tab (R-COMP-53): iOS-style separate pieces
 * over the list scrolling under them — a title pill and round glass buttons, or, while the list is
 * being searched, a glass search field in the title's place — and under that row the filter chips
 * (R-COMP-54), the list's tabs. The glass is tinted ([MetoGlassDefaults.chromeTint]) and blurs the
 * nearest `LocalMetoBackdropState`; the chrome has no background of its own. The chips are
 * `MetoFilterChip`s: neutral pills at rest, with the bottom bar's selection lens on the chosen
 * one. Each chip owns its lens' backdrop and never reads the page's (R-COMP-54, ADR 0053).
 *
 * @param isSearching the search bar holds the title row's place.
 * @param filter the filter pill that is chosen.
 * @param archivedUnreadCount unread messages waiting in the Archive, worn by its pill (ADR 0033).
 * @param searchFieldState the text of the search box, held by the screen (R-PERF-10); only the
 *   term the typing settles on is reported through [onSearchQueryChange].
 * @param searchFocus focused as the bar appears, so the keyboard comes up with it.
 */
@Composable
internal fun ConversationsTopChrome(
    isSearching: Boolean,
    filter: ConversationListFilter,
    archivedUnreadCount: Int,
    searchFieldState: TextFieldState,
    searchFocus: FocusRequester,
    onSearchQueryChange: (query: String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onFilterSelect: (ConversationListFilter) -> Unit,
    onAddFriendClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            targetState = isSearching,
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec())) togetherWith
                    (fadeOut(motion.defaultEffectsSpec()) + scaleOut(motion.defaultSpatialSpec()))
            },
            label = "conversationsChrome",
        ) { searching ->
            if (searching) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MetoGlassIconButton(onClick = onCloseSearch, tint = MetoGlassDefaults.chromeTint) {
                        Icon(
                            painter = painterResource(MetoIcons.Close),
                            contentDescription = stringResource(Res.string.conversations_search_close),
                        )
                    }
                    ConversationsSearchField(
                        fieldState = searchFieldState,
                        focusRequester = searchFocus,
                        onQueryChange = onSearchQueryChange,
                        modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.sm),
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ConversationsTitlePill(
                        title = stringResource(Res.string.conversations_title),
                        modifier = Modifier.weight(1f).padding(end = MetoSpacing.sm),
                    )
                    MetoGlassIconButton(onClick = onOpenSearch, tint = MetoGlassDefaults.chromeTint) {
                        Icon(
                            painter = painterResource(MetoIcons.Search),
                            contentDescription = stringResource(Res.string.conversations_search_open),
                        )
                    }
                    MetoGlassIconButton(onClick = onAddFriendClick, tint = MetoGlassDefaults.chromeTint) {
                        Icon(
                            painter = painterResource(MetoIcons.PersonAdd),
                            contentDescription = stringResource(Res.string.conversations_action_add_friend),
                        )
                    }
                }
            }
        }
        ConversationFilterPills(
            selected = filter,
            archivedUnreadCount = archivedUnreadCount,
            onSelect = onFilterSelect,
            modifier = Modifier.padding(horizontal = MetoSpacing.xs),
        )
    }
}

/** A title in a tinted glass pill, as tall as the round buttons beside it. */
@Composable
private fun ConversationsTitlePill(title: String, modifier: Modifier = Modifier) {
    MetoGlassSurface(
        modifier = modifier,
        shape = CircleShape,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MetoSpacing.touchTarget)
                .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The glass field the search bar carries: the search icon, the term (with the hint behind it while
 * it is empty) and a clear button. Like the chat's search field, what the typing settles on reaches
 * the list after a pause — the keystrokes stay in the field (R-PERF-10).
 */
@OptIn(FlowPreview::class)
@Composable
private fun ConversationsSearchField(
    fieldState: TextFieldState,
    focusRequester: FocusRequester,
    onQueryChange: (query: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)
    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS.milliseconds)
            .distinctUntilChanged()
            .collect { text -> currentOnQueryChange(text) }
    }
    val hasText by remember(fieldState) { derivedStateOf { fieldState.text.isNotEmpty() } }
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    MetoGlassSurface(
        modifier = modifier,
        shape = CircleShape,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = MetoSpacing.touchTarget)
                .padding(start = MetoSpacing.md, end = MetoSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Search),
                contentDescription = null,
                tint = if (hasText) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(SearchIconSize),
            )
            SearchFieldText(
                fieldState = fieldState,
                focusRequester = focusRequester,
                onDone = { keyboard?.hide() },
                modifier = Modifier.weight(1f),
            )
            AnimatedVisibility(
                visible = hasText,
                enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
            ) {
                IconButton(onClick = { fieldState.clearText() }) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.conversations_search_clear),
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(ClearIconSize),
                    )
                }
            }
        }
    }
}

/** The term itself, with the hint waiting behind it while the field is empty. */
@Composable
private fun SearchFieldText(
    fieldState: TextFieldState,
    focusRequester: FocusRequester,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEmpty by remember(fieldState) { derivedStateOf { fieldState.text.isEmpty() } }
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        if (isEmpty) {
            Text(
                text = stringResource(Res.string.conversations_search_placeholder),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            state = fieldState,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onDone() },
        )
    }
}

/**
 * The filter chips — the list's tabs: one row of `MetoFilterChip`s (R-COMP-54), one of them
 * chosen. The row scrolls sideways when it must. A choice is not felt with a haptic (R-FB-2).
 */
@Composable
private fun ConversationFilterPills(
    selected: ConversationListFilter,
    archivedUnreadCount: Int,
    onSelect: (ConversationListFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        ConversationListFilter.entries.forEach { option ->
            val label = stringResource(option.label())
            val archivedUnread = option == ConversationListFilter.Archived && archivedUnreadCount > 0
            MetoFilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                // "Archive 3" needs the unit: a screen reader gets the sentence, not the badge.
                semanticsLabel = if (archivedUnread) {
                    pluralStringResource(
                        Res.plurals.conversations_filter_archived_unread,
                        archivedUnreadCount,
                        archivedUnreadCount,
                    )
                } else {
                    label
                },
            ) {
                Text(text = label)
                // A chat that is put away still receives messages (ADR 0033), so its place in the
                // list says how much is waiting there: the pill wears the Archive's unread count.
                if (archivedUnread) {
                    // The chip's own row spaces the two texts (MetoFilterChip).
                    Text(
                        text = if (archivedUnreadCount > MAX_ARCHIVE_COUNT) {
                            "$MAX_ARCHIVE_COUNT+"
                        } else {
                            archivedUnreadCount.toString()
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** Counts above this are worn as "99+", like a row's unread badge. */
private const val MAX_ARCHIVE_COUNT = 99

@Composable
private fun ConversationListFilter.label(): StringResource = when (this) {
    ConversationListFilter.All -> Res.string.conversations_filter_all
    ConversationListFilter.Unread -> Res.string.conversations_filter_unread
    ConversationListFilter.Muted -> Res.string.conversations_filter_muted
    ConversationListFilter.Archived -> Res.string.conversations_filter_archived
}
