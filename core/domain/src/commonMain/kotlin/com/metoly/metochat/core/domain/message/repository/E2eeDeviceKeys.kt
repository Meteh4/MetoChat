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
}
