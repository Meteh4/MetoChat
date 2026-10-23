@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_seen_by_action
import com.metoly.metochat.feature.chat.impl.resources.chat_seen_by_line
import com.metoly.metochat.feature.chat.impl.ui.model.GroupReceiptUi
import org.jetbrains.compose.resources.stringResource

/**
 * "Seen by Ada, Grace" under the last message of a run that a group has read (ADR 0046). A tap
 * opens the list of who has seen it and who has not yet. The text is one line; the full names are
 * in that list. The touch target is at least 48 dp, drawn around a small label.
 */
@Composable
internal fun SeenByLine(
    receipt: GroupReceiptUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val names = remember(receipt) { receipt.seen.joinToString(separator = ", ") { it.name } }
    val action = stringResource(Res.string.chat_seen_by_action)
    Text(
        text = stringResource(Res.string.chat_seen_by_line, names),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(role = Role.Button, onClickLabel = action, onClick = onClick)
            .padding(horizontal = MetoSpacing.xs),
    )
}
