@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoFilterChip
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_activities
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_animals
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_flags
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_food
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_hearts
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_people
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_recent
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_smileys
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_category_travel
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_picker_empty_body
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_picker_empty_title
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_picker_search_clear
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_picker_search_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_reaction_search_results
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Searchable, categorized emoji picker, shown by [ReactionPickerSheet] when the message menu's
 * "More reactions" (`+`) asks for the whole set.
 *
 * Keystrokes remain inside [searchField] (`R-PERF-10`), category tabs use [MetoFilterChip]
 * (`R-COMP-54`), section headers use [MetoSectionCaption] (`R-COMP-48`), and empty searches use
 * [MetoEmptyState] (`R-COMP-49`).
 */
@Composable
internal fun ReactionEmojiPicker(
    recentReactions: ImmutableList<String>,
    selectedReaction: String?,
    onSelectEmoji: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    searchField: TextFieldState = rememberTextFieldState(),
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val categories = remember(recentReactions) { ReactionEmojiCatalog.visibleCategories(recentReactions) }
    var selectedCategory by rememberSaveable {
        mutableStateOf(ReactionEmojiCatalog.initialCategory(recentReactions))
    }
    LaunchedEffect(categories) {
        if (selectedCategory !in categories) {
            selectedCategory = ReactionEmojiCatalog.initialCategory(recentReactions)
        }
    }

    val hasQuery by remember(searchField) { derivedStateOf { searchField.text.isNotBlank() } }
    val emojis by remember(recentReactions, searchField) {
        derivedStateOf {
            ReactionEmojiCatalog.resolve(searchField.text.toString(), selectedCategory, recentReactions)
        }
    }
    val gridState = rememberLazyGridState()
    LaunchedEffect(selectedCategory, hasQuery) { gridState.scrollToItem(0) }

    Column(modifier = modifier.fillMaxWidth().height(PickerPanelHeight)) {
        ReactionPickerHeader(
            searchField = searchField,
            hasQuery = hasQuery,
            matchCount = emojis.size,
            categories = categories,
            selectedCategory = selectedCategory,
            onSelectCategory = { selectedCategory = it },
            onSearchSubmit = { dismissKeyboard() },
        )
        Spacer(Modifier.height(MetoSpacing.xs))
        ReactionEmojiGrid(
            emojis = emojis,
            selectedReaction = selectedReaction,
            enabled = enabled,
            state = gridState,
            onClearSearch = { searchField.clearText() },
            onSelectEmoji = { emoji ->
                dismissKeyboard()
                onSelectEmoji(emoji)
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}

@Composable
private fun ReactionPickerHeader(
    searchField: TextFieldState,
    hasQuery: Boolean,
    matchCount: Int,
    categories: ImmutableList<ReactionEmojiCategory>,
    selectedCategory: ReactionEmojiCategory,
    onSelectCategory: (ReactionEmojiCategory) -> Unit,
    onSearchSubmit: () -> Unit,
) {
    ReactionSearchField(
        state = searchField,
        hasQuery = hasQuery,
        onSearchSubmit = onSearchSubmit,
        modifier = Modifier.padding(horizontal = MetoSpacing.lg),
    )
    AnimatedVisibility(
        visible = !hasQuery,
        enter = expandVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
            fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
            fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
    ) {
        ReactionCategoryStrip(
            categories = categories,
            selectedCategory = selectedCategory,
            onSelectCategory = onSelectCategory,
            modifier = Modifier.padding(top = MetoSpacing.sm),
        )
    }
    Spacer(Modifier.height(MetoSpacing.sm))
    MetoSectionCaption(
        title = stringResource(if (hasQuery) Res.string.chat_reaction_search_results else selectedCategory.labelRes()),
        badge = if (hasQuery && matchCount > 0) matchCount.toString() else null,
        modifier = Modifier.padding(horizontal = MetoSpacing.lg),
    )
}

@Composable
private fun ReactionSearchField(
    state: TextFieldState,
    hasQuery: Boolean,
    onSearchSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MetoTextField(
        state = state,
        label = stringResource(Res.string.chat_reaction_picker_search_placeholder),
        leadingIcon = MetoIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearchSubmit() },
        trailingIcon = if (hasQuery) {
            {
                IconButton(onClick = { state.clearText() }) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.chat_reaction_picker_search_clear),
                    )
                }
            }
        } else {
            null
        },
        modifier = modifier,
    )
}

@Composable
private fun ReactionCategoryStrip(
    categories: ImmutableList<ReactionEmojiCategory>,
    selectedCategory: ReactionEmojiCategory,
    onSelectCategory: (ReactionEmojiCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    LaunchedEffect(selectedCategory, categories) {
        val index = categories.indexOf(selectedCategory)
        if (index >= 0) rowState.animateScrollToItem(index)
    }
    LazyRow(
        state = rowState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = MetoSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        items(items = categories, key = { it.name }, contentType = { CONTENT_TYPE_CATEGORY }) { category ->
            MetoFilterChip(
                selected = category == selectedCategory,
                onClick = { onSelectCategory(category) },
                icon = if (category == ReactionEmojiCategory.Recent) MetoIcons.History else null,
            ) {
                Text(stringResource(category.labelRes()))
            }
        }
    }
}

@Composable
private fun ReactionEmojiGrid(
    emojis: ImmutableList<String>,
    selectedReaction: String?,
    enabled: Boolean,
    state: LazyGridState,
    onClearSearch: () -> Unit,
    onSelectEmoji: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = MetoSpacing.touchTarget),
        state = state,
        modifier = modifier,
        contentPadding = PaddingValues(start = MetoSpacing.md, end = MetoSpacing.md, bottom = MetoSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        if (emojis.isEmpty()) {
            item(key = KEY_EMPTY, span = { GridItemSpan(maxLineSpan) }, contentType = CONTENT_TYPE_EMPTY) {
                MetoEmptyState(
                    icon = MetoIcons.Mood,
                    title = stringResource(Res.string.chat_reaction_picker_empty_title),
                    body = stringResource(Res.string.chat_reaction_picker_empty_body),
                    action = {
                        FilledTonalButton(onClick = onClearSearch, modifier = Modifier.heightIn(min = MetoSpacing.touchTarget)) {
                            Text(stringResource(Res.string.chat_reaction_picker_search_clear))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.lg),
                )
            }
        }
        items(items = emojis, key = { it }, contentType = { CONTENT_TYPE_EMOJI }) { emoji ->
            ReactionEmojiCell(
                emoji = emoji,
                isSelected = emoji == selectedReaction,
                enabled = enabled,
                onClick = { onSelectEmoji(emoji) },
            )
        }
    }
}

private fun ReactionEmojiCategory.labelRes(): StringResource = when (this) {
    ReactionEmojiCategory.Recent -> Res.string.chat_reaction_category_recent
    ReactionEmojiCategory.Smileys -> Res.string.chat_reaction_category_smileys
    ReactionEmojiCategory.People -> Res.string.chat_reaction_category_people
    ReactionEmojiCategory.Hearts -> Res.string.chat_reaction_category_hearts
    ReactionEmojiCategory.Animals -> Res.string.chat_reaction_category_animals
    ReactionEmojiCategory.Food -> Res.string.chat_reaction_category_food
    ReactionEmojiCategory.Activities -> Res.string.chat_reaction_category_activities
    ReactionEmojiCategory.Travel -> Res.string.chat_reaction_category_travel
    ReactionEmojiCategory.Flags -> Res.string.chat_reaction_category_flags
}

private val PickerPanelHeight = 360.dp
private const val KEY_EMPTY = "empty"
private const val CONTENT_TYPE_CATEGORY = "category"
private const val CONTENT_TYPE_EMOJI = "emoji"
private const val CONTENT_TYPE_EMPTY = "empty"
