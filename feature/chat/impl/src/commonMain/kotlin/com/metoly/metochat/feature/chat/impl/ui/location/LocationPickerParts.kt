@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_picker_clear_search
import com.metoly.metochat.feature.chat.impl.resources.location_picker_search_placeholder
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val FieldMinHeight = MetoSpacing.touchTarget
private val SearchIconSize = 20.dp
private val ClearIconSize = 18.dp
private val ProgressSize = 18.dp

/**
 * The place search in the picker's top row: the chat search bar's glass pill — a search glyph,
 * the term, a spinner while Nominatim answers and an X that clears the term and the results. The
 * search is sent only when the keyboard's search key is pressed ([onSearch]), never while typing,
 * because Nominatim forbids autocomplete; [onFocusChanged] lets the screen open the results panel
 * as soon as the field is focused, so the keyboard never covers the map's card.
 */
@Composable
internal fun PlaceSearchField(
    fieldState: TextFieldState,
    isSearching: Boolean,
    onSearch: (query: String) -> Unit,
    onClear: () -> Unit,
    onFocusChanged: (isFocused: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val hasText by remember(fieldState) { derivedStateOf { fieldState.text.isNotEmpty() } }
    Box(modifier = modifier.padding(horizontal = MetoSpacing.sm)) {
        MetoGlassSurface(shape = CircleShape, tint = MetoGlassDefaults.chromeTint, fullyBlurred = true) {
            Row(
                modifier = Modifier
                    .heightIn(min = FieldMinHeight)
                    .padding(start = MetoSpacing.md, end = MetoSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(MetoIcons.Search),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(SearchIconSize),
                )
                SearchInput(
                    fieldState = fieldState,
                    onSearch = {
                        // The results take the panel; the keyboard would only cover them.
                        dismissKeyboard()
                        onSearch(fieldState.text.toString())
                    },
                    onFocusChanged = onFocusChanged,
                    modifier = Modifier.weight(1f),
                )
                if (isSearching) {
                    CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = 2.dp)
                }
                if (hasText) {
                    IconButton(
                        onClick = {
                            fieldState.clearText()
                            onClear()
                        },
                    ) {
                        Icon(
                            painter = painterResource(MetoIcons.Cancel),
                            contentDescription = stringResource(Res.string.location_picker_clear_search),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(ClearIconSize),
                        )
                    }
                }
            }
        }
    }
}

/** The field inside the pill: the term, with the hint waiting behind it while it is empty. */
@Composable
private fun SearchInput(
    fieldState: TextFieldState,
    onSearch: () -> Unit,
    onFocusChanged: (isFocused: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEmpty by remember(fieldState) { derivedStateOf { fieldState.text.isEmpty() } }
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        if (isEmpty) {
            Text(
                text = stringResource(Res.string.location_picker_search_placeholder),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            state = fieldState,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChanged(it.isFocused) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSearch() },
        )
    }
}

/** The state of a column of results: what to show besides (or instead of) the places. */
internal enum class SearchPanelState { Hint, Searching, Empty, Results }

internal fun searchPanelState(resultCount: Int, isSearching: Boolean, hasSearched: Boolean): SearchPanelState = when {
    resultCount > 0 -> SearchPanelState.Results
    isSearching -> SearchPanelState.Searching
    hasSearched -> SearchPanelState.Empty
    else -> SearchPanelState.Hint
}

/** Two lines standing in for a name and an address while the lookup runs (R-COMP-30). */
@Composable
internal fun PlaceHeadingShimmer(modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
        MetoShimmer(
            modifier = Modifier.fillMaxWidth(TITLE_SHIMMER_FRACTION).height(ShimmerTitleHeight),
            shape = CircleShape,
        )
        MetoShimmer(
            modifier = Modifier.fillMaxWidth(SUPPORTING_SHIMMER_FRACTION).height(ShimmerLineHeight),
            shape = CircleShape,
        )
    }
}

private const val TITLE_SHIMMER_FRACTION = 0.55f
private const val SUPPORTING_SHIMMER_FRACTION = 0.85f
private val ShimmerTitleHeight = 16.dp
private val ShimmerLineHeight = 12.dp
