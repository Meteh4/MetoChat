@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.network.e2ee.DeviceKeyRemoteDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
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
 *   a `e2ee_pending:<conversationId>` marker stays behind and the next send tries again. A
 *   designated conversation never falls back to plaintext: it fails visibly instead of leaking.
 *
 * A legacy conversation is never converted: [activate] refuses one that already has messages
 * unless the caller has proof it is encrypted (a received ciphertext, `allowWithHistory`), which
 * is what keeps existing plaintext history readable and consistent.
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
     * - a designated (pending) conversation tries to pin now — network failures are thrown so the
     *   caller can wait and retry, which is what makes an offline send go out encrypted later
     *   instead of going out in the clear;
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
     * [peerId] is recorded too, so the first message of a chat still works when the chat list has
     * not stored the conversation row yet — the sender does not have to wait for a sync of what it
     * just created.
     */
    suspend fun designate(conversationId: ConversationId, peerId: String) {
        metadata.put(MetadataEntity(DESIGNATED_PREFIX + conversationId.value, peerId))
    }

    /**
     * Pins the peer key of [conversationId]. Returns `false` when the conversation cannot be
     * pinned yet (not a direct chat, not synced, peer has no key, chat has history); network
     * failures are thrown so a send can wait for the connection and try again.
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
            // The peer of a freshly created chat is recorded with its designation; the stored row
            // is the answer once the chat list has it.
            val peerId = conversation?.peerId
                ?: metadata.get(DESIGNATED_PREFIX + conversationId.value)?.takeIf { it.isNotBlank() }
                ?: return@withLock false
            // A chat that already has messages keeps the format it was written in.
            if (!allowWithHistory && conversation?.lastMessageId != null) return@withLock false

            val peerKey = deviceKeys.fetchDeviceKey(peerId) ?: return@withLock false
            metadata.put(MetadataEntity(PEER_KEY_PREFIX + conversationId.value, peerKey))
            metadata.delete(DESIGNATED_PREFIX + conversationId.value)
            true
        }
    }

    /** The pinned peer device key (Base64) of [conversationId], or `null` when it is plaintext. */
    override suspend fun pinnedPeerKey(conversationId: ConversationId): String? =
        metadata.get(PEER_KEY_PREFIX + conversationId.value)

    /** True when [conversationId] was created as an E2EE chat and is waiting for its peer key. */
    suspend fun isDesignated(conversationId: ConversationId): Boolean =
        metadata.get(DESIGNATED_PREFIX + conversationId.value) != null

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

    /** Loads (or creates) and publishes this device's identity. Callers tolerate failures. */
    suspend fun prepare(userId: String): Unit = mutex.withLock { ensureReady(userId) }

    /**
     * Publishes this device's public key — automatically after a key restore, so the account
     * advertises the restored key instead of the one of the installation it replaced.
     */
    override suspend fun publishDeviceKey() {
        mutex.withLock {
            val userId = owner.userId.value ?: return
            // A restored key replaced the one the directory knows: publish it unconditionally.
            publishedKey = null
            ensureReady(userId)
        }
    }

    /** Must be called with [mutex] held. */
    private suspend fun ensureReady(userId: String) {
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

        val identity = crypto.ensureIdentity()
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

    internal companion object {
        /**
         * Metadata key prefix of a conversation's E2EE peer device key (ADR 0048). Its presence is
         * what makes a conversation E2EE; conversations without it keep the legacy plaintext path.
         */
        const val PEER_KEY_PREFIX: String = "e2ee_peer_key:"

        /**
         * Metadata key prefix of a conversation created as E2EE that is not pinned yet; the value
         * is the id of the peer it was created with.
         */
        const val DESIGNATED_PREFIX: String = "e2ee_pending:"

        /** Which account the stored device key belongs to. */
        const val IDENTITY_OWNER_KEY: String = "e2ee_owner"

        private const val DIRECT_KIND = "direct"
    }
}
