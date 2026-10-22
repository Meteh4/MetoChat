@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.notification

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * A message of somebody else, announced **inside** the running app: the app is on screen and the
 * user is not reading that conversation. Its OS counterpart is the push notification, which covers
 * the background; the two never show up together (see `docs/adr/0013-notifications.md`).
 *
 * The announcement carries data, not a sentence: the module that draws the banner words it
 * (PROJECT_RULES R-LANG-3), exactly like the chat list words a `LastMessagePreview`.
 *
 * @property id the announced message, so the same message is never announced twice.
 * @property sender who wrote it; `null` only when the profile could not be resolved.
 * @property groupTitle what the group is called, `null` for direct conversations (and for groups
 *   without a name yet, which the UI then describes itself).
 * @property text the message text (the server shortens long ones), empty for media without a caption
 *   and for every message while the user has message previews switched off — the UI then describes
 *   the kind of message instead, which is what a push does too (ADR 0013 §6).
 * @property attachmentCount number of files (the photos of an album).
 * @property isMention whether that message calls the signed-in user by name, which is why it was
 *   announced even if the chat is muted or its notifications are off (ADR 0040).
 */
@Serializable
public data class InAppNotification(
    val id: String,
    val conversationId: ConversationId,
    val sender: UserProfile?,
    val isGroup: Boolean = false,
    val groupTitle: String? = null,
    val kind: MessageKind = MessageKind.Text,
    val text: String = "",
    val attachmentCount: Int = 0,
    @Serializable(with = InstantIso8601Serializer::class)
    val receivedAt: Instant,
    val isMention: Boolean = false,
)
