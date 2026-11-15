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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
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
 *   `e2ee_peer_key:<conversationId>` holding the peer's Base64 device key. A missing pin may
 *   instead mean a pending E2EE designation; other chats can have historical plaintext. New
 *   content requires a pinned, current direct-chat key. First contact uses a TOFU pin;
 *   comparing the safety number later upgrades identity assurance without interrupting sending.
 * - **New direct conversations are designated E2EE at creation.** Creation happens online, so the
 *   peer key is usually pinned right away; when that fails (offline, peer key not published yet)
 *   a `e2ee_pending:<conversationId>` marker stays behind. Sending waits for a pinned key and
 *   fails visibly if the peer has not published one; QR comparison is optional for the first
 *   key, but mandatory after an explicit mismatch or a detected key change. Never plaintext.
 *
 * A legacy conversation is never converted: [activate] refuses one that already has messages
 * unless the caller has proof it is encrypted (a received ciphertext, `allowWithHistory`), which
 * is what keeps existing plaintext history readable and consistent.
 *
 * **A pin can go stale.** A reinstall, a restore of a different key or an account switch on the
 * peer's side produces a new key pair while this chat still pins the old one — which used to leave
 * the conversation dead in both directions with no way out. [refreshPeerKey] asks the directory
 * whether the peer still publishes the pinned key and keeps a different one aside as a candidate;
 * nothing uses it until the user has compared the new safety number out of band and called
 * [acceptPeerKeyChange] (ADR 0048 §2.2). Once a pin exists, a changed directory key is never
 * accepted on the server's word alone; the *first* pin still uses TOFU and must be shown unverified.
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

    /** Guards [lastRefreshed]: when each conversation's pin was last compared with the directory. */
    private val refreshGate = Mutex()
    private val lastRefreshed = mutableMapOf<String, TimeMark>()

    /** A key restored or loaded into memory can open rows even if no metadata value changed. */
    private val identityRevision = MutableStateFlow(0)

    /** Prevent hundreds of sealed rows from making hundreds of identical directory requests. */
    private val lastIncomingPinAttempt = LinkedHashMap<Pair<String, String>, TimeMark>()

    internal fun observeReadiness(conversationId: ConversationId): Flow<Pair<String?, Int>> =
        combine(metadata.observe(PEER_KEY_PREFIX + conversationId.value).distinctUntilChanged(), identityRevision) { pin, revision ->
            pin to revision
        }.distinctUntilChanged()

    override fun observeKeyChanges(conversationId: ConversationId): Flow<Unit> =
        // An empty lambda rather than `{ Unit }`: the value is thrown away either way, and `Unit` as a bare expression is a compiler warning in a clean build.
        observeReadiness(conversationId).map { }

    internal fun observePinnedKeyChanges(): Flow<Pair<List<MetadataEntity>, Int>> =
        combine(metadata.observeByPrefix(PEER_KEY_PREFIX).distinctUntilChanged(), identityRevision) { pins, revision ->
            pins to revision
        }.distinctUntilChanged()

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
                        .onFailure { error ->
                            log.w { "Preparing the E2EE device key failed code=${error.mlsFailureCode().value}" }
                        }
                }
        }
    }

    /** The E2EE state of a conversation, as the message paths see it. */
    internal class State(val isE2ee: Boolean, val peerKey: String?)

    /**
     * The state of [conversationId] (ADR 0048):
     *
     * - a pinned peer key means E2EE;
     * - a designated (pending) conversation tries to pin now. A send with no pin fails visibly;
     *   it is never downgraded to plaintext when the directory cannot be reached;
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
        val userId = owner.userId.value ?: return emptyList()
        // A stored pin alone does not load this installation's private identity. Also bind an
        // identity left in memory by a previous login to the current account before opening rows.
        if (publishedFor != userId || crypto.identityOrNull() == null) {
            suspendRunCatching { prepare(userId) }
                .onFailure { error ->
                    log.w { "Preparing the E2EE identity failed code=${error.mlsFailureCode().value}" }
                }
        }
        // A ciphertext proves this chat uses E2EE, even if the peer row has not arrived yet.
        suspendRunCatching { activate(conversationId, allowWithHistory = true) }
            .onFailure { error ->
                log.w { "Pinning the peer key failed code=${error.mlsFailureCode().value}" }
            }
        val pinned = pinnedPeerKey(conversationId) ?: return emptyList()
        val peerId = peerIdOf(conversationId) ?: return emptyList()
        if (metadata.get(PEER_ACCOUNT_PREFIX + conversationId.value) != peerId) return emptyList()
        val number = crypto.safetyNumberOf(pinned) ?: return emptyList()
        val fingerprint = DeviceFingerprint(UserId(peerId), deviceId = "", fingerprint = number)
        // Never turn an explicitly rejected key into an accepted sender by retrying a ciphertext.
        return if (crypto.trustDevice(fingerprint) == TrustDecision.Untrusted) emptyList() else listOf(pinned)
    }

    /** A rejected or unhealthy trust record is distinct from a missing first key. */
    internal suspend fun isPinnedPeerKeyUntrusted(conversationId: ConversationId): Boolean {
        val pinned = pinnedPeerKey(conversationId) ?: return false
        val peerId = peerIdOf(conversationId) ?: return false
        if (metadata.get(PEER_ACCOUNT_PREFIX + conversationId.value) != peerId) return false
        val number = crypto.safetyNumberOf(pinned) ?: return false
        return crypto.trustDevice(DeviceFingerprint(UserId(peerId), "", number)) == TrustDecision.Untrusted
    }

    /**
     * Marks [conversationId] as E2EE until its peer key is pinned (a new direct conversation).
     *
     * [peerId] is recorded too, so the safety number can be shown before the first send even when
     * the chat list has not stored the conversation row yet.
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
     * Pins the peer key of [conversationId] on first use (TOFU). The directory may supply a wrong
     * first key, so the resulting chat is not identity-verified until its safety number is compared
     * out of band. Returns `false` when pinning is not possible yet; no media or content leaves
     * the device without a current pin, and a newly detected key is never adopted automatically.
     */
    suspend fun activate(conversationId: ConversationId, allowWithHistory: Boolean): Boolean {
        val userId = owner.userId.value ?: return false
        return mutex.withLock {
            if (metadata.get(PEER_KEY_PREFIX + conversationId.value) != null) return@withLock true

            val conversation = conversationOf(conversationId.value)
            if (conversation != null && conversation.kind != DIRECT_KIND) return@withLock false
            // The selected peer is recorded before the conversation row arrives. A server row
            // with a different account must not silently replace that choice, even when the new
            // account already has a verified number in another chat.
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

            // A pending change is never silently reclassified as a first-contact TOFU key.
            if (metadata.get(CHANGED_PREFIX + conversationId.value) != null) return@withLock false
            if (allowWithHistory) {
                val marker = userId to conversationId.value
                val previous = lastIncomingPinAttempt[marker]
                if (previous != null && previous.elapsedNow() < INCOMING_PIN_RETRY_INTERVAL) return@withLock false
                lastIncomingPinAttempt.remove(marker)
                lastIncomingPinAttempt[marker] = TimeSource.Monotonic.markNow()
                while (lastIncomingPinAttempt.size > MAX_INCOMING_PIN_ATTEMPTS) {
                    lastIncomingPinAttempt.remove(lastIncomingPinAttempt.keys.first())
                }
            }

            // Prepare and publish only after the incoming lookup has passed its throttle.
            // Publishing is best effort; the message header still carries the sender key.
            ensureReady(userId)
            val peerKey = deviceKeys.fetchDeviceKey(peerId) ?: return@withLock false
            // Refuse malformed or explicitly rejected first keys; neither can become TOFU.
            if (!crypto.isUsablePeerPublicKey(peerKey)) return@withLock false
            val number = crypto.safetyNumberOf(peerKey) ?: return@withLock false
            val fingerprint = DeviceFingerprint(UserId(peerId), deviceId = "", fingerprint = number)
            if (crypto.trustDevice(fingerprint) == TrustDecision.Untrusted) return@withLock false
            // Keep the account next to its pin even before the conversation row has synced. A
            // verification for a different account must never authorise a send from this chat.
            metadata.put(MetadataEntity(PEER_ACCOUNT_PREFIX + conversationId.value, peerId))
            metadata.put(MetadataEntity(PEER_KEY_PREFIX + conversationId.value, peerKey))
            metadata.delete(DESIGNATED_PREFIX + conversationId.value)
            sessionDesignations.update { it - (userId to conversationId.value) }
            lastIncomingPinAttempt.remove(userId to conversationId.value)
            true
        }
    }

    /** The pinned peer device key (Base64) of [conversationId], or `null` when it is plaintext. */
    override suspend fun pinnedPeerKey(conversationId: ConversationId): String? =
        metadata.get(PEER_KEY_PREFIX + conversationId.value)

    /** Fetches a new chat's first pin; optional comparison never marks TOFU as verified. */
    override suspend fun peerKeyForVerification(conversationId: ConversationId): String? =
        stateFor(conversationId).peerKey

    /**
     * A first-contact TOFU pin may encrypt without a scan. A rejected number, changed pin,
     * conflicting account, missing identity or pending rotation may not. The directory is
     * checked separately before an upload and on every encrypted RPC/retry.
     */
    internal suspend fun canSendToPinnedKey(conversationId: ConversationId, expectedKey: String?): Boolean {
        val key = expectedKey ?: return false
        if (owner.userId.value == null || pinnedPeerKey(conversationId) != key ||
            pendingPeerKey(conversationId) != null
        ) return false
        // A server-provided conversation row cannot replace a missing/corrupt local account
        // binding. The first directory key is TOFU only for the account selected at pin time.
        val pinnedAccount = metadata.get(PEER_ACCOUNT_PREFIX + conversationId.value)
            ?.takeIf { it.isNotBlank() && it != owner.userId.value } ?: return false
        val peerId = peerIdOf(conversationId)?.takeIf { it == pinnedAccount } ?: return false
        val number = crypto.safetyNumberOf(key) ?: return false
        val fingerprint = DeviceFingerprint(UserId(peerId), deviceId = "", fingerprint = number)
        return crypto.trustDevice(fingerprint) != TrustDecision.Untrusted
    }

    /**
     * A send needs the current directory answer, not the throttled display refresh. A different
     * key becomes a pending candidate and blocks sending until independently compared. Missing
     * keys also fail closed; network errors follow the caller's retry policy. Re-check at each
     * encrypted RPC attempt and before a media upload, even for an unverified first contact.
     */
    internal suspend fun matchesPinnedDirectoryKey(conversationId: ConversationId, expectedKey: String?): Boolean {
        val key = expectedKey ?: return false
        if (!canSendToPinnedKey(conversationId, key)) return false
        val userId = owner.userId.value ?: return false
        return mutex.withLock {
            if (!canSendToPinnedKey(conversationId, key)) return@withLock false
            ensureReady(userId)
            val peerId = peerIdOf(conversationId) ?: return@withLock false
            val published = deviceKeys.fetchDeviceKey(peerId) ?: return@withLock false
            if (pinnedPeerKey(conversationId) != key) return@withLock false
            if (published != key) {
                metadata.put(MetadataEntity(CHANGED_PREFIX + conversationId.value, published))
                return@withLock false
            }
            canSendToPinnedKey(conversationId, key)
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
    override suspend fun pendingPeerKey(conversationId: ConversationId): String? =
        metadata.get(CHANGED_PREFIX + conversationId.value)

    /**
     * Compares the pin of [conversationId] with what the directory holds, and keeps a different key
     * aside as [pendingPeerKey]. Never replaces the pin.
     *
     * Throttled per conversation ([REFRESH_INTERVAL]): the chat asks on every emission of the
     * timeline — every reaction, read cursor and send — and a directory round trip for each of
     * those would be pure noise. A failure is silent: the caller either has a working key or a
     * visibly sealed message, and the next visit asks again.
     */
    override suspend fun refreshPeerKey(conversationId: ConversationId): String? {
        val pinned = pinnedPeerKey(conversationId) ?: return null
        val key = conversationId.value
        val shouldAsk = refreshGate.withLock {
            val last = lastRefreshed[key]
            if (last != null && last.elapsedNow() < REFRESH_INTERVAL) {
                false
            } else {
                lastRefreshed[key] = TimeSource.Monotonic.markNow()
                true
            }
        }
        if (!shouldAsk) return pendingPeerKey(conversationId)

        val userId = owner.userId.value ?: return null
        return mutex.withLock {
            // The pin may have been accepted or replaced while the directory was answering.
            if (pinnedPeerKey(conversationId) != pinned) return@withLock pendingPeerKey(conversationId)
            val peerId = peerIdOf(conversationId) ?: return@withLock pendingPeerKey(conversationId)
            ensureReady(userId)
            val published = suspendRunCatching { deviceKeys.fetchDeviceKey(peerId) }
                .onFailure { error ->
                    log.w { "Asking the directory for the peer key failed code=${error.mlsFailureCode().value}" }
                }
                .getOrNull()
                ?: return@withLock pendingPeerKey(conversationId)

            if (published == pinned) {
                // The pin is current after all: nothing stays behind to confuse the next screen.
                metadata.delete(CHANGED_PREFIX + key)
                null
            } else {
                metadata.put(MetadataEntity(CHANGED_PREFIX + key, published))
                published
            }
        }
    }

    /**
     * Pins [pendingPeerKey] of [conversationId] only if it is still [expectedPeerKey], the key whose
     * safety number the user compared. A directory update while the dialog is open fails closed.
     */
    override suspend fun acceptPeerKeyChange(
        conversationId: ConversationId,
        expectedPeerKey: String,
    ): String? = mutex.withLock {
        val key = conversationId.value
        val candidate = metadata.get(CHANGED_PREFIX + key) ?: return@withLock null
        if (candidate != expectedPeerKey || candidate == metadata.get(PEER_KEY_PREFIX + key) ||
            !crypto.isUsablePeerPublicKey(candidate)
        ) return@withLock null
        metadata.put(MetadataEntity(PEER_KEY_PREFIX + key, candidate))
        metadata.delete(CHANGED_PREFIX + key)
        // The pin was compared by the user just now; do not spend a round trip on the next emission.
        refreshGate.withLock { lastRefreshed[key] = TimeSource.Monotonic.markNow() }
        candidate
    }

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

    override suspend fun peerAccountOf(conversationId: ConversationId): UserId? {
        val selected = peerIdOf(conversationId) ?: return null
        if (pinnedPeerKey(conversationId) != null &&
            metadata.get(PEER_ACCOUNT_PREFIX + conversationId.value) != selected
        ) return null
        return UserId(selected)
    }

    /** Loads (or creates) and publishes this device's identity. Callers tolerate failures. */
    suspend fun prepare(userId: String): Unit = mutex.withLock { ensureReady(userId) }

    /**
     * Publishes this device's public key — automatically after a key restore, so the account
     * advertises the restored key instead of the one of the installation it replaced.
     */
    override suspend fun publishDeviceKey() {
        mutex.withLock {
            val userId = owner.userId.value ?: return
            val identity = prepareIdentity(userId)
            // An imported identity may already be cached before this explicit publish. Notify
            // local ciphertext readers even when publishing fails; they must use the local key.
            identityRevision.update { it + 1 }
            // This explicit operation is used after key restore/linking: surface a failed publish so
            // the caller does not report that a key change is complete before peers can find it.
            deviceKeys.publishDeviceKey(identity.deviceId, identity.publicKey, identity.keyId)
            publishedKey = identity.publicKey
        }
    }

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
            log.w {
                "Publishing the device key failed code=${error.mlsFailureCode().value}; retrying on next use"
            }
        }
    }

    /** Must be called with [mutex] held. */
    private suspend fun prepareIdentity(userId: String): DeviceIdentity {
        val previousKey = crypto.identityOrNull()?.publicKey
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
        if (previousKey != identity.publicKey) identityRevision.update { it + 1 }
        return identity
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

        /**
         * Metadata key prefix of a peer key the directory holds that the conversation is **not**
         * pinned to yet — a peer that reinstalled and published a new key. Its presence is what the
         * chat reads as "the safety number changed"; the value becomes the pin only on an explicit
         * accept.
         */
        const val CHANGED_PREFIX: String = "e2ee_peer_key_changed:"

        /** How often one conversation asks the directory whether its pin is still current. */
        private val REFRESH_INTERVAL: Duration = 30.seconds

        /** Minimum interval between first-contact lookups triggered by received ciphertext. */
        private val INCOMING_PIN_RETRY_INTERVAL: Duration = 2.seconds
        private const val MAX_INCOMING_PIN_ATTEMPTS: Int = 128

        /** Which account the stored device key belongs to. */
        const val IDENTITY_OWNER_KEY: String = "e2ee_owner"

        private const val DIRECT_KIND = "direct"
    }
}
