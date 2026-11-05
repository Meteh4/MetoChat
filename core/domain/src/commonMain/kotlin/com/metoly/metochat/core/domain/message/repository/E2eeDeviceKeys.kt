@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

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

    /** Local pin/identity readiness, without a directory fetch or private-key exposure. */
    public fun observeKeyChanges(conversationId: ConversationId): Flow<Unit> = flowOf(Unit)

    /**
     * The locally recorded account of this direct chat. Conflicting conversation metadata must
     * return `null`: neither a local comparison record nor new trust may be assigned to a row
     * whose peer account does not match the pinned account. Implementations without a local peer
     * binding remain unverified in Security details.
     */
    public suspend fun peerAccountOf(conversationId: ConversationId): UserId? = null

    /**
     * Obtains the first directory key for a newly designated chat. A current first-use pin can
     * encrypt before optional out-of-band comparison; its local trust record stays unknown, while
     * the normal chat shows a neutral encryption indicator (ADR 0060). Does not convert legacy
     * plaintext history or accept later key changes automatically. Implementations
     * without activation may only return a key they have already pinned.
     */
    public suspend fun peerKeyForVerification(conversationId: ConversationId): String? =
        pinnedPeerKey(conversationId)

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
     * the user compares its safety number on an independent channel and accepts it
     * ([acceptPeerKeyChange]) — trusting a changed key on the server's word would undo the pin.
     * The original key at first contact remains TOFU.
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
     * Replaces the pin of [conversationId] with [expectedPeerKey] only if it is still the pending
     * candidate the user just compared out of band. Returns the newly pinned key, or `null` if
     * another directory result replaced it (or there was no pending change). A changed candidate
     * must never be accepted on the strength of a safety number shown for a different key.
     */
    public suspend fun acceptPeerKeyChange(conversationId: ConversationId, expectedPeerKey: String): String?
}
