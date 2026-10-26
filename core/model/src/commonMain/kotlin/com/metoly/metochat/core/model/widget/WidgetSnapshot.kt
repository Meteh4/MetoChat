@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.widget

import kotlinx.serialization.Serializable

/**
 * The complete, self-contained payload a home-screen widget renders (ADR 0049 §2). Written as JSON
 * to a shared app-private file by `WidgetSnapshotPublisher` and read, offline, by the Android and
 * iOS widgets. It carries no domain objects and no secrets: only what is already drawn in the chat
 * list, plus file names of locally cached avatars.
 *
 * @property signedIn `false` when nobody is signed in; the widgets then ask the user to open the app.
 * @property showPreviews the notification "show previews" switch. When `false`, [WidgetMessage.text]
 *   and [WidgetChat.subtitle] are `null` everywhere and only [WidgetContentKind] labels are shown —
 *   the plaintext is never written to the shared file at all.
 * @property unreadTotal total unread messages across every conversation, including the Archive.
 * @property chats rows of the "Chats" widget, in the chat list's own order (pinned first, newest).
 * @property messages rows of the "Latest message" widget, newest incoming message first.
 * @property updatedAtEpochMillis when the snapshot was built, for the widget's "updated" caption.
 */
@Serializable
public data class WidgetSnapshot(
    val signedIn: Boolean,
    val showPreviews: Boolean,
    val unreadTotal: Int,
    val chats: List<WidgetChat> = emptyList(),
    val messages: List<WidgetMessage> = emptyList(),
    val updatedAtEpochMillis: Long = 0L,
)
