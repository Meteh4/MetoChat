@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/**
 * Everything known about the messages of one conversation.
 *
 * @property viewerId the signed-in user the timeline belongs to (tells own messages apart).
 * @property messages stored messages, newest first.
 * @property outgoing own messages not confirmed by the server yet, newest first. A disputed
 * attempt ([MessageError.ConfirmationUnknown]) may share a client id with an older stored row:
 * both remain visible until the user resolves the failed attempt. A delivery whose MLS response was
 * lost ([MessageError.DeliveryUnknown]) stays disputed until exact server confirmation resolves it.
 * @property hasOlderMessages whether older messages can still be loaded.
 * @property isLoaded false until a device or remote snapshot is known. Stored messages are shown
 * while the newest page refreshes, so a refresh never makes an already-known timeline loading again.
 */
@Serializable
public data class MessageTimeline(
    val viewerId: UserId,
    val messages: List<Message> = emptyList(),
    val outgoing: List<OutgoingMessage> = emptyList(),
    val hasOlderMessages: Boolean = false,
    val isLoaded: Boolean = false,
)
