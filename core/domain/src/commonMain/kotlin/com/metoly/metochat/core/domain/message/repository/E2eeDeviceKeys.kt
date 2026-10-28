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

    /**
     * Publishes (or replaces) this device's public key for the signed-in account.
     *
     * Unlike best-effort startup preparation, this explicit operation throws when the directory
     * cannot accept the key so a restore/link flow does not report completion prematurely.
     */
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

    /**
     * The peer key the directory holds for [conversationId] when it differs from the pinned one,
     * or `null` when there is nothing to tell.
     *
     * A pin is written once and a peer that reinstalls gets a new key pair, so the pin *can* go
     * stale. This is the candidate a stale pin leaves behind: it is **not** used for anything until
     * the user accepts it ([acceptPeerKeyChange]) — trusting a key the server just handed over
     * would undo the pin.
     */
    public suspend fun pendingPeerKey(conversationId: ConversationId): String?

    /**
     * Asks the directory whether [conversationId]'s peer still publishes the pinned key, and
     * records the answer as [pendingPeerKey] when it does not. Returns the new key, or `null` when
     * nothing changed (or the directory could not be asked).
     *
     * Called when an E2EE chat opens and after a message is refused as untrusted, so a peer that
     * reinstalled is noticed instead of the chat going quietly dead (ADR 0048 §2.2).
     */
    public suspend fun refreshPeerKey(conversationId: ConversationId): String?

    /**
     * Replaces the pin of [conversationId] with the key the directory holds, after the user read the
     * new safety number off the peer's screen and accepted it. Returns the key now pinned, or `null`
     * when there was no pending change to accept.
     */
    public suspend fun acceptPeerKeyChange(conversationId: ConversationId): String?
}
