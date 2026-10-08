package com.metoly.metochat.feature.conversations.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.serialization.Serializable

/**
 * One row of the chat list, ready to render (R-PERF-8).
 *
 * @property nickname the peer's handle including the "@" prefix.
 * @property lastMessage beginning of the newest message, `null` before the first one.
 * @property isLastMessageMine the newest message was sent by the signed-in user ("You: …").
 * @property timestamp time of the newest activity, e.g. "14:05", Yesterday or "5 Oct".
 * @property unreadBadge e.g. "3" or "99+", `null` when everything is read.
 */
@Immutable
@Serializable
internal data class ConversationItemUi(
    val id: String,
    val nickname: String,
    val fullName: String?,
    val avatarUrl: String?,
    val isOnline: Boolean,
    val lastMessage: String? = null,
    val isLastMessageMine: Boolean = false,
    val timestamp: DateLabel? = null,
    val unreadBadge: String? = null,
)
