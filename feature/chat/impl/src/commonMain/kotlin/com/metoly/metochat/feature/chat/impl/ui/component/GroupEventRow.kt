@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_added
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_added_you
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_left
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_left_you
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_removed
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_removed_you
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_title_changed
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_photo_changed
import com.metoly.metochat.feature.chat.impl.resources.chat_group_event_photo_removed
import com.metoly.metochat.feature.chat.impl.ui.model.GroupEventItemUi
import org.jetbrains.compose.resources.stringResource

/** A legacy membership event or opened MLS title event, separate from interactive bubbles. */
@Composable
internal fun GroupEventRow(event: GroupEventItemUi, modifier: Modifier = Modifier) {
    val text = when (event.event.kind) {
        GroupMembershipEvent.Kind.MemberAdded -> if (event.isMine) {
            stringResource(Res.string.chat_group_event_added_you, event.event.memberName)
        } else {
            stringResource(Res.string.chat_group_event_added, event.event.actorName, event.event.memberName)
        }
        GroupMembershipEvent.Kind.MemberRemoved -> if (event.isMine) {
            stringResource(Res.string.chat_group_event_removed_you, event.event.memberName)
        } else {
            stringResource(Res.string.chat_group_event_removed, event.event.actorName, event.event.memberName)
        }
        GroupMembershipEvent.Kind.MemberLeft -> if (event.isMine) {
            stringResource(Res.string.chat_group_event_left_you)
        } else {
            stringResource(Res.string.chat_group_event_left, event.event.memberName)
        }
        GroupMembershipEvent.Kind.TitleChanged ->
            stringResource(Res.string.chat_group_event_title_changed, event.event.newTitle.orEmpty())
        GroupMembershipEvent.Kind.PhotoChanged ->
            stringResource(
                if (event.event.newPhoto == null) Res.string.chat_group_event_photo_removed
                else Res.string.chat_group_event_photo_changed,
            )
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = MetoSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
            )
        }
        Text(
            text = event.time,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
