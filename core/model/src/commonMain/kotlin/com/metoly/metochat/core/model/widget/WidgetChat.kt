@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.widget

import kotlinx.serialization.Serializable

/**
 * One row of the "Chats" home-screen widget (ADR 0049 §3).
 *
 * @property title the peer's display name / @handle for a direct chat, or the group title.
 * @property subtitle the newest message's text, or `null` when there is none or previews are off.
 * @property subtitleKind the fallback category used to describe [subtitle] when it is `null`.
 * @property unreadCount how many messages arrived and are still unread — drawn on the right.
 * @property avatarFileName file (in `WidgetContract.AVATARS_DIR`) of the peer or group photo;
 *   `null` when there is none, so the widget falls back to [initials].
 * @property initials one or two letters drawn as the avatar placeholder.
 */
@Serializable
public data class WidgetChat(
    val conversationId: String,
    val title: String,
    val isGroup: Boolean,
    val unreadCount: Int,
    val subtitle: String?,
    val subtitleKind: WidgetContentKind,
    val avatarFileName: String?,
    val initials: String,
)
