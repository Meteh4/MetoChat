@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_seen_by_section_not_seen
import com.metoly.metochat.feature.chat.impl.resources.chat_seen_by_section_seen
import com.metoly.metochat.feature.chat.impl.resources.chat_seen_by_leaf_note
import com.metoly.metochat.feature.chat.impl.resources.chat_seen_by_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_seen_by_title
import com.metoly.metochat.feature.chat.impl.ui.model.GroupReaderUi
import com.metoly.metochat.feature.chat.impl.ui.model.GroupReceiptUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

/** Same height as the group sheets, so the glass sheets of a group read alike. */
private const val SEEN_BY_CONTENT_HEIGHT = 0.92f

private const val KEY_SEEN = "seen"
private const val KEY_NOT_SEEN = "notSeen"
private const val CONTENT_TYPE_CAPTION = "seenByCaption"
private const val CONTENT_TYPE_READER = "seenByReader"

/**
 * Who in a group has seen one of the signed-in user's messages (ADR 0046): the members who have
 * read it first, then the members who have not yet. Each is a person tile, as in the other people
 * sheets (ADR 0019). Read-only: nothing here changes the message.
 *
 * Every row is a **member account**, never a device: the sheet cannot say anything about an
 * individual phone of another person, and it does not try to (P03-046). The footer states that limit
 * in the same breath as the counts, so the two are never read apart.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeenBySheet(
    receipt: GroupReceiptUi,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    val total = receipt.seen.size + receipt.notSeen.size
    // Strings are resolved here: the lazy list's builder is not composable.
    val seenTitle = stringResource(Res.string.chat_seen_by_section_seen)
    val notSeenTitle = stringResource(Res.string.chat_seen_by_section_not_seen)
    MetoGlassModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(SEEN_BY_CONTENT_HEIGHT)
                .navigationBarsPadding()
                .padding(horizontal = MetoSpacing.lg),
        ) {
            ChatSheetHeader(
                title = stringResource(Res.string.chat_seen_by_title),
                subtitle = stringResource(Res.string.chat_seen_by_subtitle, receipt.seen.size, total),
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = MetoSpacing.md, bottom = MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                readerSection(keyPrefix = KEY_SEEN, title = seenTitle, readers = receipt.seen)
                readerSection(keyPrefix = KEY_NOT_SEEN, title = notSeenTitle, readers = receipt.notSeen)
            }
            // P03-046: the honest scope of what this sheet can say. A read cursor is an account fact
            // (ADR 0046) — one member reading on one device moves the cursor for that member's
            // account — while the Delivery Service only ever recorded one group ciphertext at one
            // epoch (ADR 0077). Nothing here may be read as "every device of these people has this
            // message", so the sheet says what the numbers are instead of leaving the guess out.
            Text(
                text = stringResource(Res.string.chat_seen_by_leaf_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = MetoSpacing.sm, bottom = MetoSpacing.md),
            )
        }
    }
}

/** A caption and the tiles of one group of readers; a section with nobody in it is left out. */
private fun LazyListScope.readerSection(
    keyPrefix: String,
    title: String,
    readers: ImmutableList<GroupReaderUi>,
) {
    if (readers.isEmpty()) return
    item(key = "$keyPrefix:caption", contentType = CONTENT_TYPE_CAPTION) {
        MetoSectionCaption(title = title)
    }
    items(
        items = readers,
        key = { reader -> "$keyPrefix:${reader.userId}" },
        contentType = { CONTENT_TYPE_READER },
    ) { reader ->
        UserTile(title = reader.name, avatarUrl = reader.avatarUrl, userId = reader.userId)
    }
}
