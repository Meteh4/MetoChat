@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidateUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/** How many members the list matches at once; the rest are found by typing, like any filter. */
private const val MAX_MATCHES = 50

/** How many rows fit above the field; the rest scroll. */
private const val VISIBLE_ROWS = 5

/** A name longer than this is not a mention being typed, it is an ordinary sentence with an `@`. */
private const val MAX_QUERY_LENGTH = 32

/** One row shape for the whole list, so the picker reuses its composables while scrolling. */
private const val CONTENT_TYPE_MEMBER = "mention_member"

private val RowHeight = 52.dp
private val AvatarSize = 32.dp

/**
 * The `@` that is being typed right now, and who it can mean.
 *
 * @property start index of the `@` in the field; what picking replaces.
 * @property query what has been typed after it, possibly empty (the list then shows everyone).
 * @property matches the members to list, best first.
 */
@Immutable
internal data class MentionDraft(
    val start: Int,
    val query: String,
    val matches: ImmutableList<MentionCandidateUi>,
)

/**
 * Reads the mention being typed at [cursor] (ADR 0040).
 *
 * The `@` only counts at the start of the text or after anything that is not a letter or a digit —
 * an address such as `me@metochat.app` opens no list — and the fragment after it must be a prefix
 * of a member's name or handle, so the list closes by itself as soon as the name is complete or
 * the sentence moves on. A name may contain spaces (`@Ada Lovelace`), which is why the fragment is
 * measured from the `@` and not from the last word.
 *
 * @param dismissed the fragment the user closed with Escape; it never reopens for the same one.
 */
internal fun mentionDraftAt(
    text: String,
    cursor: Int,
    candidates: ImmutableList<MentionCandidateUi>,
    dismissed: String? = null,
): MentionDraft? {
    if (candidates.isEmpty() || cursor <= 0 || cursor > text.length) return null
    val at = text.lastIndexOf('@', startIndex = cursor - 1)
    if (at < 0) return null
    if (at > 0 && text[at - 1].isLetterOrDigit()) return null
    val query = text.substring(at + 1, cursor)
    if (query.length > MAX_QUERY_LENGTH || query.any { it == '\n' || it == '@' }) return null
    if (query == dismissed) return null
    val matches = candidates.filter { candidate -> candidate.matches(query) }.take(MAX_MATCHES).toImmutableList()
    if (matches.isEmpty()) return null
    return MentionDraft(start = at, query = query, matches = matches)
}

/** What follows `@` when [MentionCandidateUi] is picked: its name and a space, ready for the next word. */
internal fun MentionCandidateUi.token(): String = "@$insertName "

/** Whether the name or the handle starts a word of [query], so "@Lov" finds "Ada Lovelace". */
private fun MentionCandidateUi.matches(query: String): Boolean {
    if (query.isBlank()) return true
    val needle = query.trimStart().lowercase()
    if (insertName.lowercase().startsWith(needle)) return true
    if (handle.removePrefix("@").lowercase().startsWith(needle)) return true
    return insertName.lowercase().split(' ').any { word -> word.startsWith(needle) }
}

/**
 * The member list of the composer's `@` (ADR 0040), floating just above the glass field.
 *
 * It stays out of the text's way: one row per member, the highlighted row follows the arrow keys
 * (and scrolls into view) and a tap (or Enter) writes the name into the field. It shows five rows
 * at a time so the chat stays readable, and it never appears in a direct chat (there is nobody else
 * to call).
 */
@Composable
internal fun MentionSuggestions(
    draft: MentionDraft,
    highlightedIndex: Int,
    onPick: (MentionCandidateUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    // A new query starts at the top; afterwards the arrow keys keep the highlighted row in view.
    LaunchedEffect(draft.query) { listState.scrollToItem(0) }
    LaunchedEffect(highlightedIndex, draft.matches.size) {
        if (draft.matches.isEmpty()) return@LaunchedEffect
        listState.animateScrollToItem(highlightedIndex.coerceIn(0, draft.matches.lastIndex))
    }
    MetoGlassSurface(
        modifier = modifier.fillMaxWidth().padding(bottom = MetoSpacing.xs),
        shape = RoundedCornerShape(MetoSpacing.lg),
        fullyBlurred = true,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.heightIn(max = RowHeight * VISIBLE_ROWS).padding(vertical = MetoSpacing.xxs),
        ) {
            itemsIndexed(
                draft.matches,
                key = { _, member -> member.userId },
                contentType = { _, _ -> CONTENT_TYPE_MEMBER },
            ) { index, member ->
                MentionRow(
                    member = member,
                    isHighlighted = index == highlightedIndex,
                    onClick = { onPick(member) },
                    modifier = Modifier.background(
                        if (index == highlightedIndex) {
                            colors.primary.copy(alpha = HIGHLIGHTED_ALPHA)
                        } else {
                            Color.Transparent
                        },
                    ),
                )
            }
        }
    }
}

private const val HIGHLIGHTED_ALPHA = 0.12f

@Composable
private fun MentionRow(
    member: MentionCandidateUi,
    isHighlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = RowHeight)
            .clip(RoundedCornerShape(MetoSpacing.sm))
            .clickable(onClick = onClick)
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        MetoAvatar(
            imageUrl = member.avatarUrl,
            userId = member.userId,
            contentDescription = null,
            size = AvatarSize,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = member.name,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = member.handle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
