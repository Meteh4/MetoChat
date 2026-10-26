@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull

/**
 * Notification preferences of the signed-in user and the mute state of one conversation
 * (see `docs/adr/0013-notifications.md`).
 *
 * Preferences belong to the server: it decides what it sends, so a change is stored there and the
 * app only mirrors it. Offline, the last known values stay visible and a change reports a network
 * error instead of pretending it was saved.
 */
public interface NotificationRepository {

    /**
     * The stored preferences, live-updated while collected. A new account starts with
     * [NotificationPreferences.Default] until the server answers.
     */
    public fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>>

    /**
     * The preferences the **server confirmed** on this device, or `null` when they are not known
     * yet (ADR 0050, R-PUSH-3).
     *
     * A caller that would show *more* than the server's generic push must use this instead of
     * [observePreferences]: a process just started by a push otherwise reads
     * [NotificationPreferences.Default] before its first refresh and could reveal a preview the
     * user switched off on another device. Implementations whose observed value is already
     * authoritative can keep this default; an offline-first repository overrides it to ask the
     * server again and answers `null` while offline or when that request fails.
     */
    public suspend fun confirmedPreferences(): NotificationPreferences? =
        observePreferences().firstOrNull()?.getOrNull()

    /** Stores the preferences (online only) and mirrors the server's answer. */
    public suspend fun updatePreferences(preferences: NotificationPreferences): EmptyResult<NotificationError>

    /**
     * Silences ([mutedUntil] in the future) or unsilences (`null`) one conversation for the signed-in
     * user. The stored chat list shows the change at once; the server is told in the same call and
     * the previous state comes back when it refuses.
     */
    public suspend fun setConversationMuted(conversationId: ConversationId, mutedUntil: Instant?): EmptyResult<ConversationError>
}
