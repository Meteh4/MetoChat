package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat_body
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat_title
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_body
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_body_mine
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_for_everyone
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_for_me
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_title
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_selected_body_many
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_selected_body_one
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_selected_title
import com.metoly.metochat.feature.chat.impl.resources.chat_dialog_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_always
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_dialog_title
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_eight_hours
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_one_hour
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_one_week
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Confirms deleting a message. While the sender may still delete it for everyone, both choices
 * are offered (stacked, the destructive one first); otherwise only "Delete for me". [note] adds a
 * second paragraph (e.g. that a whole album goes).
 */
@Composable
internal fun MessageDeletionDialog(
    deletion: MessageDeletionUi,
    onDelete: (forEveryone: Boolean) -> Unit,
    onDismiss: () -> Unit,
    note: String? = null,
) {
    val destructive = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.chat_delete_message_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                Text(
                    stringResource(
                        if (deletion.canDeleteForEveryone) Res.string.chat_delete_message_body_mine else Res.string.chat_delete_message_body,
                    ),
                )
                if (note != null) Text(note)
            }
        },
        confirmButton = {
            if (deletion.canDeleteForEveryone) {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { onDelete(true) }, colors = destructive) {
                        Text(stringResource(Res.string.chat_delete_message_for_everyone))
                    }
                    TextButton(onClick = { onDelete(false) }, colors = destructive) {
                        Text(stringResource(Res.string.chat_delete_message_for_me))
                    }
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(Res.string.chat_dialog_cancel))
                    }
                }
            } else {
                TextButton(onClick = { onDelete(false) }, colors = destructive) {
                    Text(stringResource(Res.string.chat_delete_message_for_me))
                }
            }
        },
        dismissButton = if (deletion.canDeleteForEveryone) {
            null
        } else {
            {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(Res.string.chat_dialog_cancel))
                }
            }
        },
    )
}

/** Confirms removing selected messages from this device. */
@Composable
internal fun SelectedMessagesDeletionDialog(
    count: Int,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val destructive = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = {
            Text(
                stringResource(
                    if (count == 1) Res.string.chat_delete_message_title else Res.string.chat_delete_selected_title,
                ),
            )
        },
        text = {
            if (count == 1) {
                Text(stringResource(Res.string.chat_delete_selected_body_one))
            } else {
                Text(stringResource(Res.string.chat_delete_selected_body_many, count))
            }
        },
        confirmButton = {
            TextButton(onClick = onDelete, colors = destructive) {
                Text(stringResource(Res.string.chat_delete_message_for_me))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.chat_dialog_cancel))
            }
        },
    )
}

/**
 * Asks how long notifications of this chat stay off. The choices are the mutes the server
 * understands: a duration, or "until I switch them back on" (a far-future instant).
 */
@Composable
internal fun MuteConversationDialog(
    onSelect: (MuteDuration) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.NotificationsOff), contentDescription = null) },
        title = { Text(stringResource(Res.string.chat_mute_dialog_title)) },
        text = {
            Column {
                MuteDuration.entries.forEach { duration ->
                    TextButton(onClick = { onSelect(duration) }, modifier = Modifier.fillMaxWidth()) {
                        Text(text = stringResource(duration.label()), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.chat_dialog_cancel))
            }
        },
    )
}

private fun MuteDuration.label(): StringResource = when (this) {
    MuteDuration.OneHour -> Res.string.chat_mute_one_hour
    MuteDuration.EightHours -> Res.string.chat_mute_eight_hours
    MuteDuration.OneWeek -> Res.string.chat_mute_one_week
    MuteDuration.Always -> Res.string.chat_mute_always
}

/** Confirms deleting the whole chat with [peerName]; the buttons are disabled while it runs. */
@Composable
internal fun ChatDeletionDialog(
    peerName: String,
    isDeleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.chat_delete_chat_title)) },
        text = { Text(stringResource(Res.string.chat_delete_chat_body, peerName)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !isDeleting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                val motion = MaterialTheme.motionScheme
                // The label gives way to a spinner while the chat is being deleted.
                AnimatedContent(
                    targetState = isDeleting,
                    transitionSpec = { fadeIn(motion.fastEffectsSpec()).togetherWith(fadeOut(motion.fastEffectsSpec())) },
                    contentAlignment = Alignment.Center,
                    label = "deleteChatConfirm",
                ) { deleting ->
                    if (deleting) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.error, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Text(stringResource(Res.string.chat_delete_chat_confirm))
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) {
                Text(stringResource(Res.string.chat_dialog_cancel))
            }
        },
    )
}
