@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Surface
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
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_search_clear
import com.metoly.metochat.feature.chat.impl.resources.chat_search_close
import com.metoly.metochat.feature.chat.impl.resources.chat_search_count
import com.metoly.metochat.feature.chat.impl.resources.chat_search_count_capped
import com.metoly.metochat.feature.chat.impl.resources.chat_search_placeholder
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** As tall as the round glass buttons beside it, like the peer pill of the top bar. */
private val FieldMinHeight = 48.dp
private val SearchIconSize = 20.dp
private val ClearIconSize = 18.dp
private val ProgressSize = 18.dp
private const val COUNT_BADGE_ALPHA = 0.72f

/** Above this many matches the bar says "99+" instead of counting on. */
private const val CountCap = 99

/**
 * How long typing pauses before the term reaches the search: the same pause the friend search
 * uses, and the keystrokes stay in the field (R-PERF-10). Plaintext chats ask the server; encrypted
 * chats search the opened timeline on the device (ADR 0054).
 */
private const val SearchDebounceMillis = MetoUserSearch.DEBOUNCE_MILLIS

/**
 * The floating bar of the conversation search destination. It has a
 * round glass X to close it and a glass field carrying the search icon, the term, a clear button
 * and the number of matches. Like the top bar it is tinted glass ([MetoGlassDefaults.chromeTint])
 * over the messages scrolling underneath (the nearest `LocalMetoBackdropState`).
 *
 * @param resultCount the matches found so far, `null` while they are not known (the field is then
 *   empty after the term).
 * @param hasMoreResults more matches are waiting than the ones listed; the count is then shown
 *   as "30+", because it counts what arrived, not what exists.
 * @param isSearching a page of matches is on its way; the field shows a spinner for it.
 * @param fieldState the text of the box. Only the term the typing settled on is reported through
 *   [onQueryChange], so the search hears one query per pause.
 * @param focusRequester focused as the bar appears, so the keyboard comes up with it.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun ChatSearchBar(
    resultCount: Int?,
    hasMoreResults: Boolean,
    isSearching: Boolean,
    fieldState: TextFieldState,
    focusRequester: FocusRequester,
    onQueryChange: (query: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)
    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }
            .debounce(SearchDebounceMillis.milliseconds)
            .distinctUntilChanged()
            .collect { text -> currentOnQueryChange(text) }
    }
    val hasText by remember(fieldState) { derivedStateOf { fieldState.text.isNotEmpty() } }
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onClose, tint = MetoGlassDefaults.chromeTint) {
            Icon(
                painter = painterResource(MetoIcons.ArrowBack),
                contentDescription = stringResource(Res.string.chat_search_close),
            )
        }
        // Takes the room between the button and the edge, like the peer pill of the top bar.
        Box(modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.sm)) {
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
                        tint = if (hasText) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(SearchIconSize),
                    )
                    SearchField(
                        fieldState = fieldState,
                        focusRequester = focusRequester,
                        onDone = { dismissKeyboard() },
                        modifier = Modifier.weight(1f),
                    )
                    if (isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(ProgressSize),
                            strokeWidth = 2.dp,
                            color = colors.primary,
                        )
                    } else if (resultCount != null) {
                        SearchResultCount(count = resultCount, hasMore = hasMoreResults)
                    }
                    AnimatedVisibility(
                        visible = hasText,
                        enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                        exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
                    ) {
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
        }
    }
}

/** The glass field itself: the term, with the hint waiting behind it while it is empty. */
@Composable
private fun SearchField(
    fieldState: TextFieldState,
    focusRequester: FocusRequester,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEmpty by remember(fieldState) { derivedStateOf { fieldState.text.isEmpty() } }
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        if (isEmpty) {
            Text(
                text = stringResource(Res.string.chat_search_placeholder),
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
 * How many matches the term found, capped so the field keeps its width: "12 matches", "30+" while
 * more pages are waiting, "99+" once counting stops being useful.
 */
@Composable
private fun SearchResultCount(count: Int, hasMore: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = colors.primaryContainer.copy(alpha = COUNT_BADGE_ALPHA),
        contentColor = colors.onPrimaryContainer,
    ) {
        Text(
            text = if (count > CountCap || hasMore) {
                stringResource(Res.string.chat_search_count_capped, minOf(count, CountCap))
            } else {
                pluralStringResource(Res.plurals.chat_search_count, count, count)
            },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
        )
    }
}
