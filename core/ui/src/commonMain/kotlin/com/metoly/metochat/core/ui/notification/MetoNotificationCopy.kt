@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.resources.Res
import com.metoly.metochat.core.ui.resources.ui_notification_audio
import com.metoly.metochat.core.ui.resources.ui_notification_document
import com.metoly.metochat.core.ui.resources.ui_notification_group_body
import com.metoly.metochat.core.ui.resources.ui_notification_group_untitled
import com.metoly.metochat.core.ui.resources.ui_notification_location
import com.metoly.metochat.core.ui.resources.ui_notification_mention_body
import com.metoly.metochat.core.ui.resources.ui_notification_mention_group_body
import com.metoly.metochat.core.ui.resources.ui_notification_new_message
import com.metoly.metochat.core.ui.resources.ui_notification_photo
import com.metoly.metochat.core.ui.resources.ui_notification_photos
import com.metoly.metochat.core.ui.resources.ui_notification_poll
import com.metoly.metochat.core.ui.resources.ui_notification_sticker
import com.metoly.metochat.core.ui.resources.ui_notification_video
import com.metoly.metochat.core.ui.resources.ui_notification_voice
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The words of one announcement: who wrote (title) and what (body).
 *
 * One announcement has two surfaces — the in-app banner while the app is on screen and the native
 * desktop notification while it is in the background (ADR 0042) — and they must not disagree about
 * what arrived, so both read the wording from here.
 */
@Immutable
@Serializable
public data class MetoNotificationCopy(
    /** The group's title, or the sender in a direct chat. */
    public val title: String,
    /** The mention wording, the group wording, or the message itself. */
    public val body: String,
)

/** Worded like the push notification of the same message (ADR 0013, ADR 0040). */
@Composable
public fun InAppNotification.toNotificationCopy(): MetoNotificationCopy {
    val sender = sender
    val senderName = sender.displayNameOrNickname()
    val title = if (isGroup) {
        groupTitle?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.ui_notification_group_untitled)
    } else {
        senderName
    }
    val description = description()
    val body = when {
        isMention && isGroup && sender != null -> stringResource(
            Res.string.ui_notification_mention_group_body,
            senderName,
            description,
        )
        isMention -> stringResource(Res.string.ui_notification_mention_body, description)
        isGroup && sender != null -> stringResource(
            Res.string.ui_notification_group_body,
            senderName,
            description,
        )
        else -> description
    }
    return MetoNotificationCopy(title = title, body = body)
}

/** What the message says, or what it is when it has no text (a photo, a voice message…). */
@Composable
private fun InAppNotification.description(): String =
    text.takeIf { it.isNotBlank() } ?: kindLabel(kind, attachmentCount)

@Composable
private fun kindLabel(kind: MessageKind, attachmentCount: Int): String = when (kind) {
    MessageKind.Text, MessageKind.System, MessageKind.Deleted -> stringResource(Res.string.ui_notification_new_message)
    MessageKind.Image -> stringResource(Res.string.ui_notification_photo)
    MessageKind.MultiImage -> pluralStringResource(
        Res.plurals.ui_notification_photos,
        attachmentCount.coerceAtLeast(1),
        attachmentCount.coerceAtLeast(1),
    )
    MessageKind.Video -> stringResource(Res.string.ui_notification_video)
    MessageKind.Audio -> stringResource(Res.string.ui_notification_voice)
    MessageKind.AudioFile -> stringResource(Res.string.ui_notification_audio)
    MessageKind.Document -> stringResource(Res.string.ui_notification_document)
    MessageKind.Location -> stringResource(Res.string.ui_notification_location)
    MessageKind.Sticker -> stringResource(Res.string.ui_notification_sticker)
    MessageKind.Poll -> stringResource(Res.string.ui_notification_poll)
    MessageKind.Unsupported -> stringResource(Res.string.ui_notification_new_message)
    // Nothing is readable in the notification until the device decrypts the row (ADR 0048).
    MessageKind.Encrypted -> stringResource(Res.string.ui_notification_new_message)
}

private fun UserProfile?.displayNameOrNickname(): String {
    val profile = this ?: return ""
    return profile.displayName?.takeIf { it.isNotBlank() } ?: "@${profile.username}"
}
