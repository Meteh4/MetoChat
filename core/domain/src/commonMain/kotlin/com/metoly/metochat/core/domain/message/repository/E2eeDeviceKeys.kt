@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.conversation.ConversationId

/**
 * This device's E2EE public key in the server's key directory (`device_keys`, ADR 0048 §2.2).
 *
 * Publishing happens automatically when a conversation is activated; it has to be repeated after
 * a key restore, because the account must advertise the restored key instead of the one of the
 * installation it replaced.
 */
public interface E2eeDeviceKeys {

    /** Publishes (or replaces) this device's public key for the signed-in account. */
    public suspend fun publishDeviceKey()

    /**
     * The peer device key (Base64) [conversationId] is pinned to, `null` when the chat is a
     * plaintext one (legacy, or a group: ADR 0048 §2.4).
     *
     * This is the key that decides whether the chat is encrypted *and* the half of the safety
     * number that is not this device's, so the screen reads it from here rather than from the
     * messages.
     */
    public suspend fun pinnedPeerKey(conversationId: ConversationId): String?

    /**
     * Whether [conversationId] is (or is meant to be) end-to-end encrypted, answered from local
     * state alone: a pinned peer key, or a chat created as E2EE whose key is still being fetched.
     *
     * The screen uses it for the things an encrypted chat must not do — unfurling a link, searching
     * the server — which have to be decided before the peer key exists, too.
     */
    public suspend fun isEndToEnd(conversationId: ConversationId): Boolean
}
