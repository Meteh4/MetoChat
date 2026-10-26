@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.widget

import kotlinx.serialization.Serializable

/**
 * One message of the "Latest message" home-screen widget (ADR 0049 §4). The widget shows exactly
 * one of these at a time and walks through the list with previous/next controls.
 *
 * @property chatTitle name of the conversation the message belongs to (the group name or the peer).
 * @property senderName who wrote it — the peer in a direct chat, the member in a group.
 * @property avatarFileName file (in `WidgetContract.AVATARS_DIR`) of the sender's photo.
 * @property text the plaintext body/caption/label, or `null` when there is none or previews are off.
 * @property contentKind the fallback category used to describe the message when [text] is `null`.
 * @property sentAtEpochMillis when it was sent; the widget formats this in the user's locale.
 * @property unreadCount unread messages of the conversation, drawn as a badge.
 */
@Serializable
public data class WidgetMessage(
    val messageId: String,
    val conversationId: String,
    val chatTitle: String,
    val isGroup: Boolean,
    val senderName: String,
    val senderInitials: String,
    val avatarFileName: String?,
    val text: String?,
    val contentKind: WidgetContentKind,
    val sentAtEpochMillis: Long,
    val unreadCount: Int,
)
