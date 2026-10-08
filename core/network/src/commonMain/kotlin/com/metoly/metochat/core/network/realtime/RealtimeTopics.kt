package com.metoly.metochat.core.network.realtime

/**
 * Private Broadcast topics and events. Source of truth for names and access rules:
 * `supabase/migrations/20261008200000_messaging.sql`.
 */
internal object RealtimeTopics {

    /** Per-user topic; the database signals [CONVERSATIONS_CHANGED] when the chat list changes. */
    fun inbox(userId: String): String = "inbox:$userId"

    /** Per-conversation topic: database [MESSAGES_CHANGED] signals and client [TYPING] events. */
    fun conversation(conversationId: String): String = "conversation:$conversationId"

    const val CONVERSATIONS_CHANGED: String = "conversations_changed"
    const val MESSAGES_CHANGED: String = "messages_changed"
    const val TYPING: String = "typing"

    /** Key of the conversation id in database signal payloads. */
    const val CONVERSATION_ID_KEY: String = "conversation_id"
}
