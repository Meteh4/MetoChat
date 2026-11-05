@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.widget

import kotlinx.serialization.Serializable

/**
 * The complete, self-contained payload a home-screen widget renders (ADR 0049 §2). Written as JSON
 * by `WidgetSnapshotPublisher` and read, offline, by the Android and iOS widgets. A signed-in
 * snapshot may contain locally opened E2EE preview text; platform sinks MUST encrypt the entire
 * JSON with a device-only widget key before writing it to disk (especially the iOS App Group).
 * It carries no E2EE identity/group key, token or Room entity.
 *
 * @property signedIn `false` for the explicit signed-out snapshot the app writes on sign-out;
 *   `null` is never used — a missing/corrupt file is a separate state on the native side.
 * @property showPreviews the notification "show previews" switch. When `false`, [WidgetMessage.text]
 *   and [WidgetChat.subtitle] are `null` everywhere and only [WidgetContentKind] labels are shown —
 *   message text is not in the payload at all. When true, the entire signed-in payload remains
 *   AES-GCM encrypted on disk.
 * @property darkTheme the device appearance preference (ADR 0035): `true`/`false` for a forced
 *   dark/light widget, `null` to follow the OS. Native widgets use it instead of only the system
 *   `uiMode`, so a widget never disagrees with the app's own theme setting.
 * @property unreadTotal total unread messages of the conversations shown in [chats] (Archive
 *   excluded, so the header count always matches the visible badges).
 * @property chats rows of the "Chats" widget, in the chat list's own order (pinned first, newest).
 * @property messages rows of the "Latest message" widget, newest incoming message first, balanced
 *   across conversations ([WidgetContract.PER_CHAT_CAP]).
 * @property updatedAtEpochMillis when the snapshot was built, for the widget's "Updated" caption.
 */
@Serializable
public data class WidgetSnapshot(
    val signedIn: Boolean,
    val showPreviews: Boolean,
    val darkTheme: Boolean? = null,
    val unreadTotal: Int,
    val chats: List<WidgetChat> = emptyList(),
    val messages: List<WidgetMessage> = emptyList(),
    val updatedAtEpochMillis: Long = 0L,
) {
    public companion object {
        /** What replaces the previous snapshot on sign-out / account switch (R-OFF-6). */
        public val SignedOut: WidgetSnapshot = WidgetSnapshot(
            signedIn = false,
            showPreviews = true,
            darkTheme = null,
            unreadTotal = 0,
            chats = emptyList(),
            messages = emptyList(),
            updatedAtEpochMillis = 0L,
        )
    }
}
