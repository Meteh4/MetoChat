@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat_body
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat_title
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_body
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_body_mine
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_for_everyone
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_for_everyone_offline_reason
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_for_me
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_title
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_selected_body_many
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_selected_body_one
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_selected_title
import com.metoly.metochat.feature.chat.impl.resources.chat_dialog_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_always
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_dialog_mentions_note
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_dialog_title
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_eight_hours
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_one_hour
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_one_week
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Confirms deleting a message. While the sender may still delete it for everyone, both choices
 * are offered (stacked, the one that reaches furthest first); otherwise only "Delete for me".
 * Offline, "Delete for everyone" stays in its slot disabled with the reason in the body (ADR 0005).
 * [note] adds a further paragraph (e.g. that a whole album goes).
 */
@Composable
internal fun MessageDeletionDialog(
    deletion: MessageDeletionUi,
    onDelete: (forEveryone: Boolean) -> Unit,
    onDismiss: () -> Unit,
    isOffline: Boolean = false,
    note: String? = null,
) {
    val plan = resolveMessageDeletionDialogPlan(deletion = deletion, isOffline = isOffline)
    val offlineReason = plan.offlineReasonRes?.let { stringResource(it) }
    val body = listOfNotNull(stringResource(plan.bodyRes), offlineReason, note).joinToString(separator = "\n\n")
    val forMe = MetoDialogAction(
        text = stringResource(Res.string.chat_delete_message_for_me),
        onClick = { onDelete(false) },
        isDestructive = true,
    )
    val forEveryone = MetoDialogAction(
        text = stringResource(Res.string.chat_delete_message_for_everyone),
        onClick = { onDelete(true) },
        enabled = plan.confirmEnabled,
        isDestructive = true,
    )
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_delete_message_title),
        body = body,
        icon = MetoIcons.Delete,
        tint = MaterialTheme.colorScheme.error,
        confirm = if (plan.confirmForEveryone) forEveryone else forMe,
        alternatives = if (plan.hasForMeAlternative) listOf(forMe) else emptyList(),
        dismiss = MetoDialogAction(text = stringResource(Res.string.chat_dialog_cancel), onClick = onDismiss),
    )
}

internal data class MessageDeletionDialogPlan(
    val bodyRes: StringResource,
    val offlineReasonRes: StringResource?,
    val confirmForEveryone: Boolean,
    val confirmEnabled: Boolean,
    val hasForMeAlternative: Boolean,
)

internal fun resolveMessageDeletionDialogPlan(
    deletion: MessageDeletionUi,
    isOffline: Boolean,
): MessageDeletionDialogPlan = MessageDeletionDialogPlan(
    bodyRes = if (deletion.canDeleteForEveryone) {
        Res.string.chat_delete_message_body_mine
    } else {
        Res.string.chat_delete_message_body
    },
    offlineReasonRes = if (deletion.canDeleteForEveryone && isOffline) {
        Res.string.chat_delete_message_for_everyone_offline_reason
    } else {
        null
    },
    confirmForEveryone = deletion.canDeleteForEveryone,
    confirmEnabled = !deletion.canDeleteForEveryone || !isOffline,
    hasForMeAlternative = deletion.canDeleteForEveryone,
)

/** Confirms removing selected messages from this device. */
@Composable
internal fun SelectedMessagesDeletionDialog(
    count: Int,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (count == 1) Res.string.chat_delete_message_title else Res.string.chat_delete_selected_title,
        ),
        body = if (count == 1) {
            stringResource(Res.string.chat_delete_selected_body_one)
        } else {
            stringResource(Res.string.chat_delete_selected_body_many, count)
        },
        icon = MetoIcons.Delete,
        tint = MaterialTheme.colorScheme.error,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.chat_delete_message_for_me),
            onClick = onDelete,
            isDestructive = true,
        ),
        dismiss = MetoDialogAction(text = stringResource(Res.string.chat_dialog_cancel), onClick = onDismiss),
    )
}

/**
 * Asks how long notifications of this chat stay off. The choices are the mutes the server
 * understands — a duration, or "until I switch them back on" (a far-future instant) — as the
 * app's tiles, one tap each.
 *
 * The note under the title says the one thing a mute does not silence: a message that calls the
 * reader by name (ADR 0040), which is also why the push chooses its mention channel.
 */
@Composable
internal fun MuteConversationDialog(
    onSelect: (MuteDuration) -> Unit,
    onDismiss: () -> Unit,
) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_mute_dialog_title),
        // A mention still reaches the user: saying so here is the only place they look when they
        // choose a duration (F-04, ADR 0040).
        body = stringResource(Res.string.chat_mute_dialog_mentions_note),
        icon = MetoIcons.NotificationsOff,
        tint = MetoSettingColors.Notifications,
        dismiss = MetoDialogAction(text = stringResource(Res.string.chat_dialog_cancel), onClick = onDismiss),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
            MuteDuration.entries.forEach { duration ->
                MetoSettingTile(title = stringResource(duration.label()), onClick = { onSelect(duration) })
            }
        }
    }
}

internal fun MuteDuration.label(): StringResource = when (this) {
    MuteDuration.OneHour -> Res.string.chat_mute_one_hour
    MuteDuration.EightHours -> Res.string.chat_mute_eight_hours
    MuteDuration.OneWeek -> Res.string.chat_mute_one_week
    MuteDuration.Always -> Res.string.chat_mute_always
}

/** Confirms deleting the whole chat with [peerName]; the dialog waits while it runs. */
@Composable
internal fun ChatDeletionDialog(
    peerName: String,
    isDeleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_delete_chat_title),
        body = stringResource(Res.string.chat_delete_chat_body, peerName),
        icon = MetoIcons.Delete,
        tint = MaterialTheme.colorScheme.error,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.chat_delete_chat_confirm),
            onClick = onConfirm,
            loading = isDeleting,
            isDestructive = true,
        ),
        dismiss = MetoDialogAction(text = stringResource(Res.string.chat_dialog_cancel), onClick = onDismiss),
    )
}
