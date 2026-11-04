@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.DeviceIdentity
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.e2ee.DeviceKeyRemoteDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Publishes this device's key and pins the peer key of a conversation — the part of E2EE that
 * lives between the key directory and the message store (ADR 0048 §2.2, §2.3).
 *
 * Two rules decide whether a conversation is encrypted:
 *
 * - **A conversation is E2EE when its peer key is pinned** — a metadata row
 *   `e2ee_peer_key:<conversationId>` holding the peer's Base64 device key. Everything else is a
 *   legacy plaintext conversation and keeps working exactly as before (dual-write migration).
 * - **New direct conversations are designated E2EE at creation.** Creation happens online, so the
 *   peer key is usually pinned right away; when that fails (offline, peer key not published yet)
 *   a `e2ee_pending:<conversationId>` marker stays behind. A designated conversation never
 *   falls back to plaintext; legacy sends still require an existing exact trust receipt.
 *
 * A legacy conversation is never converted: [activate] refuses one that already has messages
 * unless the caller has proof it is encrypted (a received ciphertext, `allowWithHistory`), which
 * is what keeps existing plaintext history readable and consistent.
 *
 * A reinstall can make a legacy peer pin stale. Before an encrypted legacy send,
 * [matchesVerifiedDirectoryKey] checks the directory again and records a changed candidate, but
 * never replaces the pin. Without the retired manual comparison UI this fails closed; old local
 * ciphertext can still be opened with the original identity. MLS signer pins are independent.
 * The first legacy pin used TOFU, not independent identity verification.
 */
internal class E2eeKeyManager(
    private val crypto: CryptoPlatform,
    private val deviceKeys: DeviceKeyRemoteDataSource,
    private val conversationOf: suspend (conversationId: String) -> ConversationEntity?,
    private val metadata: MetadataDao,
    private val owner: LocalDataOwner,
    applicationScope: CoroutineScope,
) : E2eeDeviceKeys {

    private val log = Logger.withTag("E2eeKeyManager")
    private val mutex = Mutex()

    /** Current-process fail-closed marker if a new chat's E2EE designation cannot be stored. */
    private val sessionDesignations = MutableStateFlow<Map<Pair<String, String>, String>>(emptyMap())

    private fun sessionPeer(conversationId: ConversationId): String? =
        owner.userId.value?.let { user -> sessionDesignations.value[user to conversationId.value] }

    /** The account whose device key has been handled in this session. */
    private var publishedFor: String? = null

    /** The public key last accepted by the directory, so it is not published again on every use. */
    private var publishedKey: String? = null

    init {
        // The identity must exist before the first message is sealed or opened, and the key must be
        // published before a peer can write back. Both are best effort: a failure is retried the
        // next time a conversation is activated.
        applicationScope.launch {
            owner.userId
                .filterNotNull()
                .distinctUntilChanged()
                .collect { userId ->
                    suspendRunCatching { prepare(userId) }
                        .onFailure { error -> log.w(error) { "Preparing the E2EE device key failed" } }
                }
        }
    }

    /** The E2EE state of a conversation, as the message paths see it. */
    internal class State(val isE2ee: Boolean, val peerKey: String?)

    /**
     * The state of [conversationId] (ADR 0048):
     *
     * - a pinned peer key means E2EE;
     * - a designated (pending) conversation tries to pin on first use. Without an existing
     *   independent legacy receipt a send fails closed, never silently becoming plaintext;
     * - everything else is a legacy plaintext conversation.
     */
    suspend fun stateFor(conversationId: ConversationId): State {
        pinnedPeerKey(conversationId)?.let { key -> return State(isE2ee = true, peerKey = key) }
        if (!isDesignated(conversationId)) return State(isE2ee = false, peerKey = null)

        val activated = activate(conversationId, allowWithHistory = false)
        return State(isE2ee = true, peerKey = if (activated) pinnedPeerKey(conversationId) else null)
    }

    /** The peer keys [conversationId] is pinned to; empty for a plaintext conversation. */
    suspend fun peerKeys(conversationId: ConversationId): List<String> {
        // A ciphertext in the conversation is proof that it is E2EE: pin the peer key even when the
        // conversation already has history. Failures only cost the pin, never the decryption.
        suspendRunCatching { activate(conversationId, allowWithHistory = true) }
            .onFailure { error -> log.w(error) { "Pinning the peer key of $conversationId failed" } }
        return listOfNotNull(pinnedPeerKey(conversationId))
    }

    /**
     * Marks [conversationId] as E2EE until its peer key is pinned (a new direct conversation).
     *
     * [peerId] binds the selected account before the chat list has stored the conversation row.
     */
    suspend fun designate(conversationId: ConversationId, peerId: String) {
        val user = owner.userId.value ?: throw IllegalStateException("No account owns this chat")
        val marker = user to conversationId.value
        sessionDesignations.update { it + (marker to peerId) }
        metadata.put(MetadataEntity(DESIGNATED_PREFIX + conversationId.value, peerId))
        if (metadata.get(DESIGNATED_PREFIX + conversationId.value) != peerId) {
            throw IllegalStateException("E2EE designation was not stored")
        }
        sessionDesignations.update { it - marker }
    }

    /**
     * Pins the peer key of [conversationId] on first use (TOFU). A directory result does not
     * establish independent identity. Returns false if no key can be pinned; the legacy send
     * guard still requires a separate, previously stored peer-scoped trust receipt.
     */
    suspend fun activate(conversationId: ConversationId, allowWithHistory: Boolean): Boolean {
        val userId = owner.userId.value ?: return false
        return mutex.withLock {
            if (metadata.get(PEER_KEY_PREFIX + conversationId.value) != null) return@withLock true

            // The identity must exist — and be published — before anybody can answer; publishing
            // is best effort, the message header carries the sender key anyway.
            ensureReady(userId)

            val conversation = conversationOf(conversationId.value)
            if (conversation != null && conversation.kind != DIRECT_KIND) return@withLock false
            // The selected peer is recorded before the conversation row arrives. A server row
            // with a different account must not silently replace that choice.
            val storedDesignation = metadata.get(DESIGNATED_PREFIX + conversationId.value)?.takeIf { it.isNotBlank() }
            val inSession = sessionPeer(conversationId)
            if (storedDesignation != null && inSession != null && storedDesignation != inSession) return@withLock false
            val designatedPeer = storedDesignation ?: inSession
            if (conversation?.peerId != null && designatedPeer != null && conversation.peerId != designatedPeer) {
                return@withLock false
            }
            val peerId = conversation?.peerId ?: designatedPeer ?: return@withLock false
            // A chat that already has messages keeps the format it was written in.
            if (!allowWithHistory && conversation?.lastMessageId != null) return@withLock false

            val peerKey = deviceKeys.fetchDeviceKey(peerId) ?: return@withLock false
            // Bind the account next to its pin even before the conversation row has synced.
            // A receipt for a different account must never authorize a send from this chat.
            metadata.put(MetadataEntity(PEER_ACCOUNT_PREFIX + conversationId.value, peerId))
            metadata.put(MetadataEntity(PEER_KEY_PREFIX + conversationId.value, peerKey))
            metadata.delete(DESIGNATED_PREFIX + conversationId.value)
            sessionDesignations.update { it - (userId to conversationId.value) }
            true
        }
    }

    /** The pinned peer device key (Base64) of [conversationId], or `null` when it is plaintext. */
    internal suspend fun pinnedPeerKey(conversationId: ConversationId): String? =
        metadata.get(PEER_KEY_PREFIX + conversationId.value)

    /**
     * The account/key pair must have been verified independently and must still be this chat's
     * pinned peer. Pending rotations, missing identities and unknown peers fail closed. This is
     * checked before media upload and again immediately before every encrypted RPC/retry.
     */
    internal suspend fun isVerifiedForSend(conversationId: ConversationId, expectedKey: String?): Boolean {
        val key = expectedKey ?: return false
        if (owner.userId.value == null || pinnedPeerKey(conversationId) != key ||
            pendingPeerKey(conversationId) != null
        ) return false
        val peerId = peerIdOf(conversationId)?.takeIf { it.isNotBlank() && it != owner.userId.value } ?: return false
        val number = crypto.safetyNumberOf(key) ?: return false
        val fingerprint = DeviceFingerprint(UserId(peerId), deviceId = "", fingerprint = number)
        return crypto.trustDevice(fingerprint) == TrustDecision.Trusted
    }

    /**
     * A send requires a fresh directory answer. A changed key is recorded as a pending candidate
     * and blocks legacy sending; it cannot be accepted through a server claim. An unavailable key
     * also fails closed; a network exception propagates to the caller's error/retry policy.
     * This check is repeated at each RPC attempt (and before media uploads), since a pin verified
     * yesterday does not prove which key the peer currently advertises.
     */
    internal suspend fun matchesVerifiedDirectoryKey(conversationId: ConversationId, expectedKey: String?): Boolean {
        val key = expectedKey ?: return false
        if (!isVerifiedForSend(conversationId, key)) return false
        val userId = owner.userId.value ?: return false
        return mutex.withLock {
            if (!isVerifiedForSend(conversationId, key)) return@withLock false
            ensureReady(userId)
            val peerId = peerIdOf(conversationId) ?: return@withLock false
            val published = deviceKeys.fetchDeviceKey(peerId) ?: return@withLock false
            if (pinnedPeerKey(conversationId) != key) return@withLock false
            if (published != key) {
                metadata.put(MetadataEntity(CHANGED_PREFIX + conversationId.value, published))
                return@withLock false
            }
            isVerifiedForSend(conversationId, key)
        }
    }

    /** True when [conversationId] was created as an E2EE chat and is waiting for its peer key. */
    suspend fun isDesignated(conversationId: ConversationId): Boolean =
        sessionPeer(conversationId) != null || metadata.get(DESIGNATED_PREFIX + conversationId.value) != null

    /**
     * Whether [conversationId] is encrypted, answered from local state only.
     *
     * [stateFor] needs the network to pin a peer key and throws when it cannot; this does not,
     * which is what lets the *file* upload decide before any byte leaves the device. It is the same
     * rule — a pinned peer key, or a chat created as E2EE — so the upload and the message can never
     * disagree about whether a file needs sealing.
     */
    override suspend fun isEndToEnd(conversationId: ConversationId): Boolean =
        pinnedPeerKey(conversationId) != null || isDesignated(conversationId)

    /**
     * The peer key the directory holds for [conversationId] when it differs from the pin, `null`
     * when the pin is still current (or the chat is not encrypted yet).
     */
    internal suspend fun pendingPeerKey(conversationId: ConversationId): String? =
        metadata.get(CHANGED_PREFIX + conversationId.value)

    /** The locally recorded peer of a direct chat; conflicting account rows fail closed. */
    internal suspend fun peerIdOf(conversationId: ConversationId): String? {
        val row = conversationOf(conversationId.value)
        if (row != null && row.kind != DIRECT_KIND) return null
        val fromPin = metadata.get(PEER_ACCOUNT_PREFIX + conversationId.value)?.takeIf { it.isNotBlank() }
        val fromRow = row?.peerId?.takeIf { it.isNotBlank() }
        val storedDesignation = metadata.get(DESIGNATED_PREFIX + conversationId.value)?.takeIf { it.isNotBlank() }
        val inSession = sessionPeer(conversationId)
        if (fromPin != null && fromRow != null && fromPin != fromRow) return null
        if (storedDesignation != null && inSession != null && storedDesignation != inSession) return null
        val designated = storedDesignation ?: inSession
        if (designated != null && fromPin != null && designated != fromPin) return null
        if (designated != null && fromRow != null && designated != fromRow) return null
        return fromPin ?: designated ?: fromRow
    }

    /** Loads (or creates) and publishes this device's identity. Callers tolerate failures. */
    suspend fun prepare(userId: String): Unit = mutex.withLock { ensureReady(userId) }

    /** Must be called with [mutex] held. */
    private suspend fun ensureReady(userId: String) {
        val identity = prepareIdentity(userId)
        // Publishing is only repeated until the directory accepted this key: it is a network call
        // on every conversation activation otherwise.
        if (publishedKey == identity.publicKey) return
        suspendRunCatching {
            deviceKeys.publishDeviceKey(identity.deviceId, identity.publicKey, identity.keyId)
        }.onSuccess {
            publishedKey = identity.publicKey
        }.onFailure { error ->
            log.w(error) { "Publishing the device key failed; retrying on next use" }
        }
    }

    /** Must be called with [mutex] held. */
    private suspend fun prepareIdentity(userId: String): DeviceIdentity {
        if (publishedFor != userId) {
            // The database may have belonged to another account: that account's key is gone with
            // it, so this device gets a key of its own.
            if (metadata.get(IDENTITY_OWNER_KEY) != userId) {
                crypto.forgetIdentity()
                metadata.put(MetadataEntity(IDENTITY_OWNER_KEY, userId))
                publishedKey = null
            }
            publishedFor = userId
        }
        return crypto.ensureIdentity()
    }

    internal companion object {
        /**
         * Metadata key prefix of a conversation's E2EE peer device key (ADR 0048). Its presence is
         * what makes a conversation E2EE; conversations without it keep the legacy plaintext path.
         */
        const val PEER_KEY_PREFIX: String = "e2ee_peer_key:"

        /** Locally pinned account id; survives before the new conversation has synced to Room. */
        const val PEER_ACCOUNT_PREFIX: String = "e2ee_peer_account:"

        /**
         * Metadata key prefix of a conversation created as E2EE that is not pinned yet; the value
         * is the id of the peer it was created with.
         */
        const val DESIGNATED_PREFIX: String = "e2ee_pending:"

        /** Changed legacy directory key, stored for fail-closed sends only. Never replaces a pin. */
        const val CHANGED_PREFIX: String = "e2ee_peer_key_changed:"

        /** Which account the stored device key belongs to. */
        const val IDENTITY_OWNER_KEY: String = "e2ee_owner"

        private const val DIRECT_KIND = "direct"
    }
}
