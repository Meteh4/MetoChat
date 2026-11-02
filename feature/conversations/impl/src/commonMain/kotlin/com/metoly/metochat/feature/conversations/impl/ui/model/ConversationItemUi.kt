@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * One row of the chat list, ready to render (R-PERF-8).
 *
 * @property nickname the peer's handle including the "@" prefix.
 * @property lastMessage the newest message, `null` before the first one.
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
    val lastMessage: LastMessageUi? = null,
    val isLastMessageMine: Boolean = false,
    val timestamp: DateLabel? = null,
    val unreadBadge: String? = null,
    /** Notifications of this chat are silenced right now (ADR 0013). */
    val isMuted: Boolean = false,
    /** The user pinned this chat, so it leads the list (ADR 0032). */
    val isPinned: Boolean = false,
    /** The user archived this chat, so it lives in the Archive (ADR 0033). */
    val isArchived: Boolean = false,
    val peerId: String? = null,
    val isGroup: Boolean = false,
    val groupPhotoPath: String? = null,
    @Transient val groupPhotoInline: String? = null,
)

/**
 * The newest message of a chat, summarized for one line: the text (or caption / place name) and,
 * for media, what kind it is so the row can show an icon and a label such as "Photo".
 *
 * @property text on a single line; empty when the message has none (e.g., a photo without caption).
 * @property attachmentCount photos of an album.
 * @property detail the file name of a document or the length of a voice message or video ("0:07").
 */
@Immutable
@Serializable
internal data class LastMessageUi(
    val kind: MessageKind,
    val text: String,
    val attachmentCount: Int = 0,
    val detail: String? = null,
)
