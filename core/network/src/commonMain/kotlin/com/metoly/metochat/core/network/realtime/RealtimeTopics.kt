@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

/**
 * A private Broadcast topic and every event the app listens to on it. The pool listens to all of
 * them from the moment a channel exists, so no event is missed while a second user subscribes.
 */
internal data class BroadcastTopic(val name: String, val events: Set<String>)

/**
 * Private Broadcast topics and events. Source of truth for names and access rules:
 * `supabase/migrations/20261008200000_messaging.sql`.
 */
internal object RealtimeTopics {

    /**
     * Per-user topic; the database signals [CONVERSATIONS_CHANGED] when the chat list changes,
     * [DATA_EXPORT_CHANGED] when a DSAR export job transitions state (ADR 0037),
     * [DEVICE_SESSIONS_CHANGED] when a device signs in, checks in, or is signed out (ADR 0038),
     * and [PRESENCE_CHANGED] when an authorized peer's presence or own visibility changes (ADR 0039).
     */
    fun inbox(userId: String): BroadcastTopic = BroadcastTopic(
        name = "inbox:$userId",
        events = setOf(
            CONVERSATIONS_CHANGED,
            DATA_EXPORT_CHANGED,
            DEVICE_SESSIONS_CHANGED,
            PRESENCE_CHANGED,
        ),
    )

    /** Per-conversation topic: database [MESSAGES_CHANGED] signals and client [TYPING] events. */
    fun conversation(conversationId: String): BroadcastTopic = BroadcastTopic(
        name = "conversation:$conversationId",
        events = setOf(MESSAGES_CHANGED, TYPING),
    )

    const val CONVERSATIONS_CHANGED: String = "conversations_changed"
    const val DATA_EXPORT_CHANGED: String = "data_export_changed"
    const val DEVICE_SESSIONS_CHANGED: String = "device_sessions_changed"
    const val PRESENCE_CHANGED: String = "presence_changed"
    const val MESSAGES_CHANGED: String = "messages_changed"
    const val TYPING: String = "typing"

    /** Key of the conversation id in database signal payloads. */
    const val CONVERSATION_ID_KEY: String = "conversation_id"

    /** Key of the affected user id in presence signal payloads. */
    const val USER_ID_KEY: String = "user_id"
}
