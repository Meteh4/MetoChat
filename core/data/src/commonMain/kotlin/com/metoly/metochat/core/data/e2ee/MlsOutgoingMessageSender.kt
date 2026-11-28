@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.crypto.MlsProposalIntent
import com.metoly.metochat.core.crypto.MlsProtocolBytes
import com.metoly.metochat.core.crypto.MlsTransportContext
import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.message.DeliveryUnknownException
import com.metoly.metochat.core.data.message.MessagePreparationException
import com.metoly.metochat.core.data.message.MlsOutboxEnvelope
import com.metoly.metochat.core.data.message.OutboxRecord
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.dto.ConfirmMlsMessageRequestDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MlsMessageConfirmationDto
import com.metoly.metochat.core.network.message.dto.SendMlsMessageRequestDto
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private fun String.mlsDiagId(): String = if (length <= 12) this else take(12)

/** Copy-owning result from the native staged outbound operation. */
internal class MlsNativeOutgoingCandidate(
    val operationId: String,
    serializedMessage: ByteArray,
    authenticatedData: ByteArray,
    val epoch: Long,
    serializedGroupState: ByteArray,
    preStateDigest: ByteArray,
    postStateDigest: ByteArray,
    contentDigest: ByteArray,
) {
    val serializedMessage: ByteArray = serializedMessage.copyOf()
    val authenticatedData: ByteArray = authenticatedData.copyOf()
    val serializedGroupState: ByteArray = serializedGroupState.copyOf()
    val preStateDigest: ByteArray = preStateDigest.copyOf()
    val postStateDigest: ByteArray = postStateDigest.copyOf()
    val contentDigest: ByteArray = contentDigest.copyOf()

    /** Clears detached native buffers once the durable envelope owns the copies. */
    fun clear() {
        serializedMessage.fill(0)
        authenticatedData.fill(0)
        serializedGroupState.fill(0)
        preStateDigest.fill(0)
        postStateDigest.fill(0)
        contentDigest.fill(0)
    }
}

/**
 * Platform boundary for the owner/device-bound UniFFI outbound processor.
 *
 * The adapter owns the generated object and its callback lifetime. The common sender never receives
 * an OpenMLS type or a storage bridge; it sees only copied bytes and typed lifecycle operations.
 */
internal sealed interface MlsNativeGroupEpoch {
    data class Present(val value: Long) : MlsNativeGroupEpoch
    data object Missing : MlsNativeGroupEpoch
    data object Unavailable : MlsNativeGroupEpoch
}

/** A native verifier distinguishes an invalid remote Commit from local/provider unavailability. */
internal sealed interface MlsNativeGroupCommitOutcome {
    data class Applied(val lifecycle: MlsNativeGroupLifecycle) : MlsNativeGroupCommitOutcome
    /** OpenMLS refused this candidate without flushing any group state. */
    data object Rejected : MlsNativeGroupCommitOutcome
    /** The candidate could not be assessed, for example because protected storage was unavailable. */
    data object Unavailable : MlsNativeGroupCommitOutcome
}

/** Result of one exact-receipt group flush attempt; uncertainty is never proof of non-mutation. */
internal enum class MlsGroupCommitFlushResult {
    Applied,
    /** The adapter proves it never invoked native merge/flush and made no provider mutation. */
    NotStarted,
    /** A failed or ambiguous native call may already have merged or partially flushed state. */
    Unknown,
}

internal interface MlsNativeOutgoingAdapter {
    /** True only on a target that has the approved native outbound processor installed. */
    val enabled: Boolean

    suspend fun prepare(
        accountId: String,
        conversationId: String,
        localDeviceId: String,
        clientMessageId: String,
        /** The exact opaque GroupId returned by the lifecycle bootstrap; never a conversation UUID. */
        groupId: ByteArray,
        plaintext: ByteArray,
    ): MlsNativeOutgoingCandidate?

    suspend fun commit(operationId: String): Boolean

    /** Confirms the exact native post-state fence after a process restart. */
    suspend fun confirmCommitted(groupId: ByteArray, serializedGroupState: ByteArray): Boolean

    /** Discards a candidate that never crossed the local atomic commit gate. */
    suspend fun discard(operationId: String): Boolean

    /** Provisions the device credential and single-use public KeyPackage through native storage. */
    suspend fun provisionDevice(
        accountId: String,
        deviceId: String,
        keyVersion: Long,
        challenge: String,
    ): MlsNativeDeviceProvisioning? = null

    /** Creates/loads a GroupId-bound group and optionally adds approved public KeyPackages. */
    suspend fun ensureGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        memberKeyPackages: List<ByteArray>,
    ): MlsNativeGroupLifecycle? = null

    /**
     * Stages ADR 0078 §2 `readd` for one recorded fork suspicion: the named divergent leaves are
     * removed and re-added from the supplied fresh KeyPackages inside the existing group, so the
     * whole local history stays untouched. Staged only — nothing reaches the provider until the DS
     * receipt matches byte-for-byte and [commitGroup] flushes it (P04-059).
     */
    suspend fun readdForkGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        memberKeyPackages: List<ByteArray>,
    ): MlsNativeGroupLifecycle? = null

    /**
     * Stages ADR 0078 §2 `reboot`: a clean-slate provider group under [newGroupId] re-invites every
     * other leaf from fresh KeyPackages while the old group's history stays read-only. Same staging
     * contract as [readdForkGroup] — the DS receipt and [commitGroup] flush decide whether the new
     * group ever becomes authoritative (P04-059).
     */
    suspend fun rebootForkGroup(
        accountId: String,
        deviceId: String,
        oldGroupId: ByteArray,
        newGroupId: ByteArray,
        memberKeyPackages: List<ByteArray>,
    ): MlsNativeGroupLifecycle? = null

    /** Stages a forced self-update; its provider state and cadence count stay pending until receipt. */
    suspend fun selfUpdateGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): MlsNativeGroupLifecycle? = null

    /** Number of DS-accepted self-updates recorded for this protected group. */
    suspend fun selfUpdateCount(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): Long? = null

    /** Commits a pending membership mutation only after the caller checks the exact DS receipt. */
    suspend fun commitGroup(
        operationId: String,
        acceptedEpoch: Long,
        acceptedCommitHash: ByteArray,
    ): Boolean = false

    /**
     * Conservative bridge for legacy Boolean adapters. A false result carries no evidence that
     * native merge or provider flush did not start. Only a separately proven pre-call refusal may
     * return NotStarted; exceptions and cancellation must propagate.
     */
    suspend fun commitGroupChecked(
        operationId: String,
        acceptedEpoch: Long,
        acceptedCommitHash: ByteArray,
    ): MlsGroupCommitFlushResult = if (commitGroup(operationId, acceptedEpoch, acceptedCommitHash)) {
        MlsGroupCommitFlushResult.Applied
    } else {
        MlsGroupCommitFlushResult.Unknown
    }

    /** Discards an unaccepted membership mutation without flushing its staged provider writes. */
    suspend fun discardGroup(operationId: String): Boolean = false

    /** Returns the durable native epoch, distinguishing a missing group from a provider failure. */
    suspend fun currentGroupEpoch(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): MlsNativeGroupEpoch = MlsNativeGroupEpoch.Unavailable

    /** Returns only a SHA-256 fingerprint of the current epoch authenticator, never the raw value. */
    suspend fun currentEpochAuthenticatorFingerprint(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): ByteArray? = null

    /** Signs the durable local state only after its DS receipt has been checked by the caller. */
    suspend fun signGroupStateEcho(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        acceptedEpoch: Long,
        commitSequence: Long,
        acceptedCommitHash: ByteArray,
    ): ByteArray? = null

    /** Verifies a serialized echo against metadata and a device-key fingerprint trusted by the caller. */
    suspend fun verifyGroupStateEcho(
        groupId: ByteArray,
        accountId: String,
        deviceId: String,
        epoch: Long,
        commitSequence: Long,
        commitHash: ByteArray,
        epochAuthenticatorFingerprint: ByteArray,
        trustedSigningKeyFingerprint: String,
        serializedEcho: ByteArray,
    ): Boolean = false

    /** Processes an accepted Commit against an already-initialized local group. */
    suspend fun processExistingGroupCommit(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        acceptedEpoch: Long,
        acceptedCommit: ByteArray,
        acceptedCommitHash: ByteArray,
        expectedSenderAccountId: String,
        expectedSenderDeviceId: String,
    ): MlsNativeGroupCommitOutcome = MlsNativeGroupCommitOutcome.Unavailable

    /** Joins a Welcome after its exact DS commit receipt/hash and authenticated sender binding are checked. */
    suspend fun joinGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        welcome: ByteArray,
        ratchetTree: ByteArray = ByteArray(0),
        acceptedEpoch: Long,
        acceptedCommit: ByteArray,
        acceptedCommitHash: ByteArray,
        expectedSenderAccountId: String,
        expectedSenderDeviceId: String,
    ): MlsNativeGroupCommitOutcome = MlsNativeGroupCommitOutcome.Unavailable
}

/** Targets without the native OpenMLS producer fail closed; no legacy ciphertext fallback is exposed here. */
internal object UnavailableMlsNativeOutgoingAdapter : MlsNativeOutgoingAdapter {
    override val enabled: Boolean = false

    override suspend fun prepare(
        accountId: String,
        conversationId: String,
        localDeviceId: String,
        clientMessageId: String,
        groupId: ByteArray,
        plaintext: ByteArray,
    ): MlsNativeOutgoingCandidate? = null

    override suspend fun commit(operationId: String): Boolean = false

    override suspend fun confirmCommitted(groupId: ByteArray, serializedGroupState: ByteArray): Boolean = false

    override suspend fun discard(operationId: String): Boolean = false

    override suspend fun commitGroup(
        operationId: String,
        acceptedEpoch: Long,
        acceptedCommitHash: ByteArray,
    ): Boolean = false

    override suspend fun discardGroup(operationId: String): Boolean = false

    override suspend fun joinGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        welcome: ByteArray,
        ratchetTree: ByteArray,
        acceptedEpoch: Long,
        acceptedCommit: ByteArray,
        acceptedCommitHash: ByteArray,
        expectedSenderAccountId: String,
        expectedSenderDeviceId: String,
    ): MlsNativeGroupCommitOutcome = MlsNativeGroupCommitOutcome.Unavailable
}

internal sealed interface MlsOutgoingCommitResult {
    /** The provider candidate is committed and it is now legal to submit the exact transport. */
    data class Committed(val envelope: MlsOutboxEnvelope) : MlsOutgoingCommitResult

    /** The local outbox/state row is durable, but the provider flush needs a retry before network. */
    data class ProviderPending(val envelope: MlsOutboxEnvelope) : MlsOutgoingCommitResult

    /** The local write may have committed; do not overwrite the outbox from a stale memory view. */
    data object LocalCommitUnknown : MlsOutgoingCommitResult

    /** Preparation or AAD binding was refused before the local commit boundary. */
    data object Refused : MlsOutgoingCommitResult

    /**
     * The conversation's MLS group could not be resolved: no GroupId/checkpoint to prepare against
     * (P03-048). Nothing was made durable as a new ciphertext and nothing was sent, so the caller
     * blocks the message with its own reason instead of degrading to the legacy group cipher.
     */
    data object GroupUnresolved : MlsOutgoingCommitResult

    /** The committed directory contains an unapproved credential change; no ciphertext was made durable. */
    data object CredentialChangeBlocked : MlsOutgoingCommitResult
}

/**
 * Common outbound MLS coordinator.
 *
 * The order is deliberately visible in this class:
 *
 * 1. native preparation returns the exact wire bytes/AAD/epoch and candidate fence;
 * 2. [MlsAtomicCommitCoordinator.commitOutgoing] seals/inserts the outbox and candidate fence in
 *    one Room transaction;
 * 3. only after [MlsAtomicCommitResult.Applied] does the native candidate flush;
 * 4. the caller may submit the network transport only after that flush succeeds.
 *
 * A provider failure after the local write leaves the exact envelope durable and returns
 * [MlsOutgoingCommitResult.ProviderPending]; it is never submitted as a legacy ciphertext or as
 * plaintext. Cross-process recovery of that pending provider operation remains a separate evidence
 * gate until the native recovery API is added.
 */
internal class MlsOutgoingMessageSender(
    private val native: MlsNativeOutgoingAdapter,
    private val atomicCommit: MlsAtomicCommitCoordinator,
    private val remote: MessageRemoteDataSource,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Production Android supplies the owner/device provisioning and GroupId bootstrap gate. */
    private val lifecycle: MlsOutgoingLifecycle = UnavailableMlsOutgoingLifecycle,
) {
    val enabled: Boolean get() = native.enabled

    /** Called by the cadence scheduler; no provider merge occurs without an exact DS receipt. */
    suspend fun selfUpdateConversation(conversationId: String): Boolean =
        lifecycle.propose(conversationId, MlsProposalIntent.SelfUpdate)

    /** Cadence schedulers read only the native, protected accepted-update counter. */
    suspend fun selfUpdateCountConversation(conversationId: String): Long? =
        lifecycle.selfUpdateCountConversation(conversationId)

    private val mutex = Mutex()
    private val pending = mutableMapOf<String, PendingProviderCommit>()
    // A local outbox transaction can commit and then lose its response. Until durable ownership
    // and reconciliation exist, neither another prepare nor submit may proceed on this instance.
    // This is guarded by mutex and deliberately has no in-process reset.
    private var uncertainOutgoingCommit = false

    /** Point-in-time admission only; callers and independent writers are not serialized by it. */
    suspend fun isLocalCommitUncertain(): Boolean = mutex.withLock { uncertainOutgoingCommit }

    /**
     * An in-memory capability issued only after the exact native status-2 fence was observed. It is
     * intentionally not durable: after process death [prepareAndCommit] must reconstruct the exact
     * route and ask the owner-bound native provider again before a network RPC is possible.
     */
    private val ready = mutableMapOf<String, SubmissionAuthorization>()
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val log = Logger.withTag("MlsOutgoing")

    /**
     * Prepares and commits one new MLS application message. [plaintext] is consumed and cleared by
     * this method; it must contain the sealed application envelope, not a legacy ciphertext tuple.
     */
    suspend fun prepareAndCommit(
        record: OutboxRecord,
        plaintext: ByteArray,
        kind: String,
        replyToId: String? = null,
    ): MlsOutgoingCommitResult {
        try {
            return mutex.withLock {
        if (uncertainOutgoingCommit) {
            return@withLock MlsOutgoingCommitResult.LocalCommitUnknown
        }
        if (kind.isBlank()) {
            plaintext.fill(0)
            return@withLock MlsOutgoingCommitResult.Refused
        }
        val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
            ?: run {
                plaintext.fill(0)
                return@withLock MlsOutgoingCommitResult.Refused
            }
        val conversationId = record.message.conversationId.value
        val clientMessageId = record.message.clientId.value
        val localDeviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            plaintext.fill(0)
            throw cancelled
        } catch (error: Throwable) {
            log.e {
                "[MLS-DIAG] device identity lookup failed " +
                    "code=${error.mlsFailureCode().value} conversation=${conversationId.mlsDiagId()} " +
                    "client=${clientMessageId.mlsDiagId()}"
            }
            plaintext.fill(0)
            return@withLock MlsOutgoingCommitResult.Refused
        }
        log.i {
            "[MLS-DIAG] prepareAndCommit start conversation=${conversationId.mlsDiagId()} " +
                "client=${clientMessageId.mlsDiagId()} device=${localDeviceId.mlsDiagId()} " +
                "kind=$kind plaintextBytes=${plaintext.size}"
        }
        val existing = record.delivery.mlsEnvelope
        val conversation = try {
            lifecycle.ensureConversation(conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            log.e {
                "[MLS-DIAG] lifecycle bootstrap threw " +
                    "code=${error.mlsFailureCode().value} conversation=${conversationId.mlsDiagId()} " +
                    "client=${clientMessageId.mlsDiagId()}"
            }
            null
        } ?: run {
            // A durable row remains an opaque MLS retry candidate, but without the exact
            // lifecycle GroupId there is no safe native or transport route to use. In particular,
            // never fall back to the 36-byte conversation UUID representation.
            ready.remove(clientMessageId)
            return@withLock if (existing != null) {
                MlsOutgoingCommitResult.ProviderPending(existing)
            } else {
                // An unresolved group is its own typed outcome: the caller must be able to keep the
                // message blocked without re-encrypting it, and must not read a security refusal as an
                // ordinary encryption error that resets the prepared plan.
                MlsOutgoingCommitResult.GroupUnresolved
            }
        }
        val groupId = conversation.copyGroupId()
        if (conversation.checkpoint.hasCredentialReview() && existing == null) {
            log.w {
                "[MLS-DIAG] outgoing blocked by unapproved credential change " +
                    "code=${MlsFailureCode.CredentialUnavailable.value} " +
                    "conversation=${conversationId.mlsDiagId()} " +
                    "devices=${conversation.checkpoint.credentialReviewDeviceIds.size}"
            }
            groupId.fill(0)
            conversation.clear()
            plaintext.fill(0)
            return@withLock MlsOutgoingCommitResult.CredentialChangeBlocked
        }
        var candidateForCleanup: MlsNativeOutgoingCandidate? = null
        var candidateNeedsDiscard = false
        try {
            if (existing != null) {
                // A durable row is not enough to authorize a retry. Reconstruct the transport
                // projection from the row's immutable route and compare it byte-for-byte before
                // consulting the provider fence. This rejects old/partial rows and prevents a
                // server response for a reused client id from being paired with different bytes.
                if (!matchesExactTransport(
                        existing = existing,
                        accountId = accountId,
                        conversationId = conversationId,
                        localDeviceId = localDeviceId,
                        clientMessageId = clientMessageId,
                        groupId = groupId,
                    )
                ) {
                    // A previously issued in-memory capability must not survive a route change.
                    ready.remove(clientMessageId)
                    // Never reinterpret an unprovable MLS row as plaintext, direct ciphertext, or
                    // sender-key data. Keep the exact sealed row pending for explicit recovery.
                    return@withLock MlsOutgoingCommitResult.ProviderPending(existing)
                }
                if (!hasValidPostFence(existing)) {
                    ready.remove(clientMessageId)
                    // Empty/legacy/foreign state markers cannot prove a provider commit, even if a
                    // row happens to contain a transport-looking string.
                    return@withLock MlsOutgoingCommitResult.ProviderPending(existing)
                }
                val waiting = pending[clientMessageId]
                if (waiting != null && !sameEnvelope(waiting.envelope, existing)) {
                    ready.remove(clientMessageId)
                    // The in-memory staged operation is bound to the exact envelope that was
                    // sealed with it. Do not flush that operation for a row that was replaced or
                    // decoded from a different client-id attempt while this process was alive.
                    return@withLock MlsOutgoingCommitResult.ProviderPending(existing)
                }
                if (waiting != null &&
                    (waiting.kind != kind || waiting.replyToId != replyToId)
                ) {
                    ready.remove(clientMessageId)
                    // The opaque message may not be paired with a different RPC kind or quote under
                    // the same id. Keep the exact durable MLS row; fail closed instead of asking the
                    // server to apply a newly shaped request to it.
                    return@withLock MlsOutgoingCommitResult.Refused
                }
                if (waiting == null) {
                    // A process restart cannot retain the in-memory native operation. Only the
                    // exact native post-state fence may authorize the network retry; an outbox row
                    // by itself is never proof that provider state was flushed.
                    val storedGroupId = existing.copyGroupId()
                    val storedState = existing.copySerializedGroupState()
                    val confirmed = try {
                        try {
                            native.confirmCommitted(storedGroupId, storedState)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            false
                        }
                    } finally {
                        storedGroupId.fill(0)
                        storedState.fill(0)
                    }
                    return@withLock if (confirmed) {
                        rememberReady(
                            clientMessageId = clientMessageId,
                            envelope = existing,
                            kind = kind,
                            replyToId = replyToId,
                            confirmBeforeSubmit = true,
                        )
                        MlsOutgoingCommitResult.Committed(existing)
                    } else {
                        ready.remove(clientMessageId)
                        MlsOutgoingCommitResult.ProviderPending(existing)
                    }
                }
                return@withLock flushPending(clientMessageId, waiting)
            }

            // A new native candidate supersedes no prior authorization. Clear a stale capability
            // before preparation so submit() can never use an old envelope for this client id.
            ready.remove(clientMessageId)
            val nativeGroupId = groupId.copyOf()
            val nativePlaintext = plaintext.copyOf()
            val candidate = (try {
                native.prepare(
                    accountId = accountId,
                    conversationId = conversationId,
                    localDeviceId = localDeviceId,
                    clientMessageId = clientMessageId,
                    groupId = nativeGroupId,
                    plaintext = nativePlaintext,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                nativeGroupId.fill(0)
                nativePlaintext.fill(0)
            }) ?: run {
                log.e {
                    "[MLS-DIAG] native.prepare returned null " +
                        "code=${MlsFailureCode.ProviderUnavailable.value} " +
                        "conversation=${conversationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()}"
                }
                return@withLock MlsOutgoingCommitResult.Refused
            }
            candidateForCleanup = candidate
            candidateNeedsDiscard = true
            if (!candidateHasExactPostFence(candidate)) {
                log.e {
                    "[MLS-DIAG] native candidate failed post-fence validation " +
                        "code=${MlsFailureCode.InvalidInput.value} " +
                        "operation=${candidate.operationId.mlsDiagId()} epoch=${candidate.epoch} " +
                        "messageBytes=${candidate.serializedMessage.size} aadBytes=${candidate.authenticatedData.size} " +
                        "stateBytes=${candidate.serializedGroupState.size}"
                }
                if (discardCandidate(candidate.operationId)) candidateNeedsDiscard = false
                return@withLock MlsOutgoingCommitResult.Refused
            }
            if (candidate.epoch != conversation.checkpoint.epoch) {
                log.e {
                    "[MLS-DIAG] native epoch differs from committed leaf checkpoint " +
                        "code=${MlsFailureCode.StaleEpoch.value} operation=${candidate.operationId.mlsDiagId()} " +
                        "candidateEpoch=${candidate.epoch} checkpointEpoch=${conversation.checkpoint.epoch}"
                }
                if (discardCandidate(candidate.operationId)) candidateNeedsDiscard = false
                return@withLock MlsOutgoingCommitResult.Refused
            }
            val checkpointGroupId = groupId.copyOf()
            val checkpointValid = try {
                lifecycle.validateCommittedLeafSet(
                    conversationId = conversationId,
                    groupId = checkpointGroupId,
                    checkpoint = conversation.checkpoint,
                    candidateEpoch = candidate.epoch,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.w {
                    "[MLS-DIAG] committed leaf checkpoint recheck failed " +
                        "code=${error.mlsFailureCode().value} conversation=${conversationId.mlsDiagId()}"
                }
                false
            } finally {
                checkpointGroupId.fill(0)
            }
            if (!checkpointValid) {
                log.e {
                    "[MLS-DIAG] committed leaf checkpoint changed before atomic write " +
                        "code=${MlsFailureCode.StaleEpoch.value} conversation=${conversationId.mlsDiagId()}"
                }
                if (discardCandidate(candidate.operationId)) candidateNeedsDiscard = false
                return@withLock MlsOutgoingCommitResult.Refused
            }

            val transport = try {
                val exact = exactTransport(
                    accountId = accountId,
                    conversationId = conversationId,
                    localDeviceId = localDeviceId,
                    clientMessageId = clientMessageId,
                    groupId = groupId,
                    epoch = candidate.epoch,
                    serializedMessage = candidate.serializedMessage,
                ) ?: run {
                    if (discardCandidate(candidate.operationId)) candidateNeedsDiscard = false
                    return@withLock MlsOutgoingCommitResult.Refused
                }
                try {
                    if (!candidate.authenticatedData.contentEquals(exact.authenticatedData) ||
                        !candidate.contentDigest.contentEquals(exact.serializedMessageDigest)
                    ) {
                        log.e {
                            "[MLS-DIAG] native AAD or serialized-message digest mismatch " +
                                "code=${MlsFailureCode.InvalidInput.value} operation=${candidate.operationId.mlsDiagId()} " +
                                "conversation=${conversationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()}"
                        }
                        if (discardCandidate(candidate.operationId)) candidateNeedsDiscard = false
                        return@withLock MlsOutgoingCommitResult.Refused
                    }
                    exact.transport
                } finally {
                    exact.authenticatedData.fill(0)
                    exact.serializedMessageDigest.fill(0)
                }
            } catch (cancelled: CancellationException) {
                if (discardCandidate(candidate.operationId)) candidateNeedsDiscard = false
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] transport construction failed " +
                        "code=${error.mlsFailureCode().value} operation=${candidate.operationId.mlsDiagId()} " +
                        "conversation=${conversationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()}"
                }
                if (discardCandidate(candidate.operationId)) candidateNeedsDiscard = false
                return@withLock MlsOutgoingCommitResult.Refused
            }
            val request = MlsAtomicOutgoingRequest(
                localDeviceId = localDeviceId,
                groupId = groupId,
                serializedGroupState = MlsSerializedGroupState(candidate.serializedGroupState),
                conversationId = conversationId,
                clientMessageId = clientMessageId,
                epoch = candidate.epoch,
                serializedMessage = candidate.serializedMessage,
                authenticatedData = candidate.authenticatedData,
                transport = transport,
                serializedMessageDigest = candidate.contentDigest,
            )
            val envelope = MlsOutboxEnvelope(
                storedGroupId = groupId,
                epoch = candidate.epoch,
                storedSerializedMessage = candidate.serializedMessage,
                storedAuthenticatedData = candidate.authenticatedData,
                transport = transport,
                clientMessageId = clientMessageId,
                storedSerializedMessageDigest = candidate.contentDigest,
                storedSerializedGroupState = candidate.serializedGroupState,
            )
            // Once native preparation has produced the candidate, finish the local commit and the
            // provider fence as one cancellation-resistant handoff. Otherwise cancellation after
            // the Room transaction but before the pending map update could leave a durable envelope
            // paired with an in-memory native operation that no retry can name.
            // Arm before entering the local boundary: an exception, cancellation, or refusal does
            // not prove that the outbox transaction did not commit. Do not discard this candidate
            // or allow another operation on this sender until Applied has been handed to pending.
            uncertainOutgoingCommit = true
            candidateNeedsDiscard = false
            val commitResult = try {
                withContext(NonCancellable) {
                    try {
                        atomicCommit.commitOutgoing(request, record)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        MlsAtomicCommitResult.Refused(MlsAtomicCommitRefusal.InvalidInput)
                    }
                }
            } finally {
                request.clear()
            }
            val outgoingResult = withContext(NonCancellable) {
                when (commitResult) {
                    MlsAtomicCommitResult.Applied -> {
                        log.i {
                            "[MLS-DIAG] Kotlin atomic outgoing commit applied " +
                                "operation=${candidate.operationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()}"
                        }
                        val waiting = PendingProviderCommit(
                            operationId = candidate.operationId,
                            envelope = envelope,
                            kind = kind,
                            replyToId = replyToId,
                        )
                        pending[clientMessageId] = waiting
                        uncertainOutgoingCommit = false
                        // The pending map retains the exact candidate; never prepare a second MLS
                        // message on uncertainty. Native source refuses replay after an attempted
                        // flush; a matching post-fence may still be confirmed separately.
                        candidateNeedsDiscard = false
                        flushPending(clientMessageId, waiting)
                    }
                    is MlsAtomicCommitResult.Refused -> {
                        log.e {
                            "[MLS-DIAG] Kotlin atomic outgoing commit refused " +
                                "operation=${candidate.operationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()} " +
                                "code=${commitResult.reason.mlsFailureCode().value}"
                        }
                        MlsOutgoingCommitResult.LocalCommitUnknown
                    }
                    is MlsAtomicCommitResult.Replayed -> {
                        log.w {
                            "[MLS-DIAG] Kotlin atomic outgoing commit replayed " +
                                "code=${MlsFailureCode.AlreadyExists.value} " +
                                "operation=${candidate.operationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()}"
                        }
                        MlsOutgoingCommitResult.LocalCommitUnknown
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            outgoingResult
        } finally {
            if (candidateNeedsDiscard) {
                // Covers constructor/serialization/provider exceptions that occur after native
                // preparation but before the operation reached the pending map. Discard is itself
                // cancellation-resistant and fail-closed; the common candidate is still cleared
                // below even when native cleanup is unavailable.
                candidateForCleanup?.let { discardCandidate(it.operationId) }
            }
            candidateForCleanup?.clear()
            groupId.fill(0)
            conversation.clear()
        }
            }
        } finally {
            // This outer cleanup also covers cancellation while waiting for the sender mutex, before
            // the inner owner/group scope has allocated its cleanup variables.
            expectedPlaintextClear(plaintext)
        }
    }

    private fun hasValidPostFence(envelope: MlsOutboxEnvelope): Boolean {
        val state = envelope.copySerializedGroupState()
        return try {
            envelope.epoch >= 0L &&
                state.size == 34 &&
                state[0] == 1.toByte() &&
                state[1] == 2.toByte()
        } finally {
            state.fill(0)
        }
    }

    private fun candidateHasExactPostFence(candidate: MlsNativeOutgoingCandidate): Boolean {
        val markerDigest = if (candidate.serializedGroupState.size == 34) {
            candidate.serializedGroupState.copyOfRange(2, 34)
        } else {
            ByteArray(0)
        }
        return try {
            candidate.operationId.isNotBlank() &&
                candidate.epoch >= 0L &&
                candidate.serializedMessage.isNotEmpty() &&
                candidate.authenticatedData.isNotEmpty() &&
                candidate.preStateDigest.size == 32 &&
                candidate.postStateDigest.size == 32 &&
                !candidate.preStateDigest.contentEquals(candidate.postStateDigest) &&
                candidate.contentDigest.size == 32 &&
                candidate.serializedGroupState.size == 34 &&
                candidate.serializedGroupState[0] == 1.toByte() &&
                candidate.serializedGroupState[1] == 2.toByte() &&
                markerDigest.contentEquals(candidate.postStateDigest)
        } finally {
            markerDigest.fill(0)
        }
    }

    private fun rememberReady(
        clientMessageId: String,
        envelope: MlsOutboxEnvelope,
        kind: String,
        replyToId: String?,
        confirmBeforeSubmit: Boolean = false,
    ) {
        ready[clientMessageId] = SubmissionAuthorization(
            envelope = envelope,
            kind = kind,
            replyToId = replyToId,
            confirmBeforeSubmit = confirmBeforeSubmit,
        )
    }

    /** Compares the in-memory staged candidate with the durable row before flushing the candidate. */
    private fun sameEnvelope(first: MlsOutboxEnvelope, second: MlsOutboxEnvelope): Boolean {
        val groupId = first.copyGroupId()
        val message = first.copySerializedMessage()
        val authenticatedData = first.copyAuthenticatedData()
        val messageDigest = first.copySerializedMessageDigest()
        val serializedGroupState = first.copySerializedGroupState()
        return try {
            second.matches(
                expectedGroupId = groupId,
                expectedEpoch = first.epoch,
                expectedMessage = message,
                expectedAuthenticatedData = authenticatedData,
                expectedTransport = first.transport,
                expectedSerializedGroupState = serializedGroupState,
                expectedClientMessageId = first.clientMessageId,
                expectedMessageDigest = messageDigest,
            )
        } finally {
            groupId.fill(0)
            message.fill(0)
            authenticatedData.fill(0)
            messageDigest.fill(0)
            serializedGroupState.fill(0)
        }
    }

    /**
     * Rebuilds and compares the complete durable route projection before a retry can ask native
     * code to confirm its provider fence. Every byte-array copy in this check is temporary and is
     * cleared even when transport construction or a comparison refuses.
     */
    private fun matchesExactTransport(
        existing: MlsOutboxEnvelope,
        accountId: String,
        conversationId: String,
        localDeviceId: String,
        clientMessageId: String,
        groupId: ByteArray,
    ): Boolean {
        val serializedMessage = existing.copySerializedMessage()
        val storedGroupId = existing.copyGroupId()
        val storedAuthenticatedData = existing.copyAuthenticatedData()
        val storedMessageDigest = existing.copySerializedMessageDigest()
        var exact: ExactTransport? = null
        return try {
            exact = exactTransport(
                accountId = accountId,
                conversationId = conversationId,
                localDeviceId = localDeviceId,
                clientMessageId = clientMessageId,
                groupId = groupId,
                epoch = existing.epoch,
                serializedMessage = serializedMessage,
            )
            exact != null &&
                existing.clientMessageId == clientMessageId &&
                storedMessageDigest.size == 32 &&
                storedMessageDigest.contentEquals(exact.serializedMessageDigest) &&
                storedGroupId.contentEquals(groupId) &&
                storedAuthenticatedData.contentEquals(exact.authenticatedData) &&
                existing.transport == exact.transport
        } finally {
            serializedMessage.fill(0)
            storedGroupId.fill(0)
            storedAuthenticatedData.fill(0)
            storedMessageDigest.fill(0)
            exact?.authenticatedData?.fill(0)
            exact?.serializedMessageDigest?.fill(0)
        }
    }

    /**
     * Rebuilds the one canonical transport representation. The native AAD and the durable network
     * string must both be derived from this same projection; callers never invent a second encoding.
     */
    private fun exactTransport(
        accountId: String,
        conversationId: String,
        localDeviceId: String,
        clientMessageId: String,
        groupId: ByteArray,
        epoch: Long,
        serializedMessage: ByteArray,
    ): ExactTransport? = try {
        val context = MlsTransportContext(
            accountId = UserId(accountId),
            conversationId = ConversationId(conversationId),
            groupId = groupId,
            senderDeviceId = localDeviceId,
            clientMessageId = clientMessageId,
            epoch = epoch,
        )
        val envelope = MlsTransportEnvelope(
            context = context,
            message = MlsProtocolBytes(serializedMessage),
        )
        ExactTransport(
            transport = base64.encode(envelope.encode()),
            authenticatedData = envelope.authenticatedData(),
            serializedMessageDigest = envelope.copySerializedMessageDigest(),
        )
    } catch (_: Throwable) {
        null
    }

    /** Best-effort cleanup that remains available while the caller is being cancelled. */
    private suspend fun discardCandidate(operationId: String): Boolean {
        return try {
            withContext(NonCancellable) {
                native.discard(operationId)
            }
        } catch (_: Throwable) {
            // A failed discard leaves only the native pre-fence and the provider's own refusal
            // evidence. It must not be turned into a plaintext or legacy retry.
            false
        }
    }

    private data class ExactTransport(
        val transport: String,
        val authenticatedData: ByteArray,
        val serializedMessageDigest: ByteArray,
    )

    /**
     * Submits one exact, already-fenced envelope.
     *
     * This method deliberately does not accept a bare envelope as authority. The capability is
     * issued by [prepareAndCommit] only after native commit/status-2 confirmation, is bound to the
     * RPC kind/quote as well as the transport, and is rechecked against the owner-bound native fence
     * immediately before the opaque RPC. A caller that bypasses the preparation result therefore
     * cannot turn a durable MLS row into a network send. One invocation submits one group-wide
     * transport; recipient/device fan-out is the Delivery Service's distribution of those same
     * bytes, never a client-side encryption loop.
     *
     * When [confirmBeforeSubmit] is true, this is a recovery attempt after a prior response was
     * not observed. The exact P03-044 lookup runs before the idempotent public-message RPC. A hit
     * still performs that exact RPC once to recover the public message projection; it is not a new
     * encryption attempt and cannot advance the MLS epoch.
     */
    suspend fun submit(
        conversationId: String,
        clientMessageId: String,
        envelope: MlsOutboxEnvelope,
        kind: String,
        replyToId: String?,
        confirmBeforeSubmit: Boolean = false,
    ): MessageDto = mutex.withLock {
        if (uncertainOutgoingCommit) {
            throw MessagePreparationException(MessageError.ConfirmationUnknown)
        }
        val authorization = ready[clientMessageId]
            ?: throw MessagePreparationException(MessageError.ConfirmationUnknown)
        if (authorization.kind != kind || authorization.replyToId != replyToId ||
            !sameEnvelope(authorization.envelope, envelope)
        ) {
            ready.remove(clientMessageId)
            throw MessagePreparationException(MessageError.ConfirmationUnknown)
        }
        val mustConfirm = confirmBeforeSubmit || authorization.confirmBeforeSubmit

        val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
            ?: run {
                ready.remove(clientMessageId)
                throw MessagePreparationException(MessageError.ConfirmationUnknown)
            }
        val localDeviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            ready.remove(clientMessageId)
            throw MessagePreparationException(MessageError.ConfirmationUnknown)
        }
        // The durable envelope is the authoritative route after preparation. Reusing the
        // conversation UUID here would rebuild a different 36-byte identifier and invalidate the
        // native GroupId/AAD binding on the submit path.
        val groupId = envelope.copyGroupId()
        val exactRoute = try {
            matchesExactTransport(
                existing = envelope,
                accountId = accountId,
                conversationId = conversationId,
                localDeviceId = localDeviceId,
                clientMessageId = clientMessageId,
                groupId = groupId,
            )
        } finally {
            groupId.fill(0)
        }
        if (!exactRoute) {
            ready.remove(clientMessageId)
            throw MessagePreparationException(MessageError.ConfirmationUnknown)
        }

        val storedGroupId = envelope.copyGroupId()
        val storedState = envelope.copySerializedGroupState()
        val providerConfirmed = try {
            try {
                native.confirmCommitted(storedGroupId, storedState)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
        } finally {
            storedGroupId.fill(0)
            storedState.fill(0)
        }
        if (!providerConfirmed) {
            log.e {
                "[MLS-DIAG] provider confirmation failed before network submit " +
                    "code=${MlsFailureCode.ConfirmationUnknown.value} " +
                    "conversation=${conversationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()}"
            }
            ready.remove(clientMessageId)
            throw MessagePreparationException(MessageError.ConfirmationUnknown)
        }
        currentCoroutineContext().ensureActive()

        // A previously issued capability is not proof that the fork verdict is still clear.
        // This preflight is not atomic with a later verdict write or an already in-flight RPC.
        val maySubmit = try {
            lifecycle.maySubmitPreparedMessage(conversationId, accountId, localDeviceId)
        } catch (cancelled: CancellationException) {
            ready.remove(clientMessageId)
            throw cancelled
        } catch (_: Throwable) {
            false
        }
        if (!maySubmit) {
            ready.remove(clientMessageId)
            throw MessagePreparationException(MessageError.ConfirmationUnknown)
        }
        currentCoroutineContext().ensureActive()

        val exactConfirmationRequest = confirmationRequest(envelope)
        var ledgerConfirmed = false
        if (mustConfirm) {
            val confirmation = try {
                remote.confirmMlsMessage(
                    conversationId = conversationId,
                    clientId = clientMessageId,
                    request = exactConfirmationRequest,
                )
            } catch (cancelled: CancellationException) {
                // A capability that crossed the confirmation boundary is one-shot. If the
                // lookup itself timed out or was cancelled, do not let a caller reuse it without
                // rebuilding the durable-envelope recovery path.
                ready.remove(clientMessageId)
                if (cancelled is TimeoutCancellationException) throw DeliveryUnknownException(cancelled)
                throw cancelled
            } catch (error: Throwable) {
                ready.remove(clientMessageId)
                throw mapMlsRemoteFailure(error)
            }
            if (confirmation != null) {
                if (!confirmation.matchesExact(
                        accountId = accountId,
                        conversationId = conversationId,
                        clientMessageId = clientMessageId,
                        request = exactConfirmationRequest,
                    )
                ) {
                    ready.remove(clientMessageId)
                    throw MessagePreparationException(MessageError.ConfirmationUnknown)
                }
                ledgerConfirmed = true
                log.i {
                    "[MLS-DIAG] exact server confirmation found before MLS resend " +
                        "conversation=${conversationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()} " +
                        "epoch=${envelope.epoch}"
                }
            } else {
                log.i {
                    "[MLS-DIAG] exact server confirmation absent; retrying the same MLS envelope " +
                        "conversation=${conversationId.mlsDiagId()} client=${clientMessageId.mlsDiagId()} " +
                        "epoch=${envelope.epoch}"
                }
            }
        }

        if (!ledgerConfirmed) {
            // Admit the exact envelope to the additive canonical ledger before the public-message
            // RPC. A crash after this point is still safe: recovery confirms the row and then asks
            // send_mls_message for the same idempotent public projection.
            val committed = try {
                remote.commitMlsMessage(
                    conversationId = conversationId,
                    clientId = clientMessageId,
                    request = exactConfirmationRequest,
                )
            } catch (cancelled: CancellationException) {
                // The exact envelope remains durable, but this one-shot authorization must not
                // authorize a second RPC after an uncertain ledger write.
                ready.remove(clientMessageId)
                if (cancelled is TimeoutCancellationException) throw DeliveryUnknownException(cancelled)
                throw cancelled
            } catch (error: Throwable) {
                ready.remove(clientMessageId)
                throw mapMlsRemoteFailure(error)
            }
            if (!committed.matchesExact(
                    accountId = accountId,
                    conversationId = conversationId,
                    clientMessageId = clientMessageId,
                    request = exactConfirmationRequest,
                )
            ) {
                ready.remove(clientMessageId)
                throw MessagePreparationException(MessageError.ConfirmationUnknown)
            }
            ledgerConfirmed = true
        }

        log.i {
            "[MLS-DIAG] sending opaque MLS transport conversation=${conversationId.mlsDiagId()} " +
                "client=${clientMessageId.mlsDiagId()} kind=$kind transportChars=${envelope.transport.length} " +
                "afterConfirmation=$mustConfirm"
        }
        val rpcGroupIdBytes = envelope.copyGroupId()
        val rpcMessageDigest = envelope.copySerializedMessageDigest()
        val rpcGroupId = base64.encode(rpcGroupIdBytes)
        val rpcDigest = base64.encode(rpcMessageDigest)
        val result = try {
            remote.sendMlsMessage(
                conversationId = conversationId,
                clientId = clientMessageId,
                request = SendMlsMessageRequestDto(
                    transport = envelope.transport,
                    groupId = rpcGroupId,
                    epoch = envelope.epoch,
                    messageDigest = rpcDigest,
                    kind = kind,
                    replyToId = replyToId,
                ),
            )
        } catch (cancelled: CancellationException) {
            // Never leave a reusable capability behind after a send whose result is unknown.
            // Recovery must come back through prepareAndCommit(existingEnvelope), which marks
            // the next submission as confirmation-before-resend.
            ready.remove(clientMessageId)
            if (cancelled is TimeoutCancellationException) throw DeliveryUnknownException(cancelled)
            throw cancelled
        } catch (error: Throwable) {
            ready.remove(clientMessageId)
            throw mapMlsRemoteFailure(error)
        } finally {
            rpcGroupIdBytes.fill(0)
            rpcMessageDigest.fill(0)
        }
        log.i {
            "[MLS-DIAG] opaque MLS transport RPC returned conversation=${conversationId.mlsDiagId()} " +
                "client=${clientMessageId.mlsDiagId()} epoch=${envelope.epoch} rowId=${result.id.mlsDiagId()}"
        }
        // If cancellation arrives after the RPC has returned, remove the one-shot capability without
        // allowing cleanup cancellation to make a successful network call look pending forever.
        withContext(NonCancellable) {
            ready.remove(clientMessageId)
        }
        result
    }

    private fun confirmationRequest(envelope: MlsOutboxEnvelope): ConfirmMlsMessageRequestDto {
        val groupId = envelope.copyGroupId()
        val digest = envelope.copySerializedMessageDigest()
        return try {
            ConfirmMlsMessageRequestDto(
                transport = envelope.transport,
                groupId = base64.encode(groupId),
                epoch = envelope.epoch,
                messageDigest = base64.encode(digest),
            )
        } finally {
            groupId.fill(0)
            digest.fill(0)
        }
    }

    private fun MlsMessageConfirmationDto.matchesExact(
        accountId: String,
        conversationId: String,
        clientMessageId: String,
        request: ConfirmMlsMessageRequestDto,
    ): Boolean =
        senderId == accountId &&
            this.conversationId == conversationId &&
            this.clientId == clientMessageId &&
            groupId == request.groupId &&
            epoch == request.epoch &&
            transport == request.transport &&
            messageDigest == request.messageDigest

    /** A transport failure has no server verdict; preserve the envelope and stop the retry loop. */
    private fun mapMlsRemoteFailure(error: Throwable): Throwable {
        // Test doubles and future remote implementations may already provide the typed refusal.
        // Do not erase it into an infrastructure-unknown result, because EM027/other definitive
        // refusals must remain ConfirmationUnknown and non-retryable.
        if (error is MessagePreparationException || error is DeliveryUnknownException) return error
        return when (val failure = error.toRemoteFailure()) {
            RemoteFailure.Network,
            RemoteFailure.Unknown,
            -> DeliveryUnknownException(error)
            is RemoteFailure.Domain -> if (failure.code == RemoteErrorCodes.MLS_MESSAGE_CONFLICT ||
                failure.code.startsWith("EM")
            ) {
                MessagePreparationException(MessageError.ConfirmationUnknown, error)
            } else {
                error
            }
            RemoteFailure.SessionExpired -> error
        }
    }

    private suspend fun flushPending(
        clientMessageId: String,
        waiting: PendingProviderCommit,
    ): MlsOutgoingCommitResult {
        log.i {
            "[MLS-DIAG] flushing native provider operation=${waiting.operationId.mlsDiagId()} " +
                "client=${clientMessageId.mlsDiagId()}"
        }
        return try {
            if (native.commit(waiting.operationId)) {
                log.i { "[MLS-DIAG] native provider commit returned true client=${clientMessageId.mlsDiagId()}" }
                pending.remove(clientMessageId)
                rememberReady(clientMessageId, waiting.envelope, waiting.kind, waiting.replyToId)
                MlsOutgoingCommitResult.Committed(waiting.envelope)
            } else if (confirmPending(waiting.envelope)) {
                log.w {
                    "[MLS-DIAG] native provider commit returned false, but confirm succeeded " +
                        "code=${MlsFailureCode.ProviderUnavailable.value} client=${clientMessageId.mlsDiagId()}"
                }
                pending.remove(clientMessageId)
                rememberReady(clientMessageId, waiting.envelope, waiting.kind, waiting.replyToId)
                MlsOutgoingCommitResult.Committed(waiting.envelope)
            } else {
                log.e {
                    "[MLS-DIAG] native provider commit and confirm both failed " +
                        "code=${MlsFailureCode.ProviderUnavailable.value} client=${clientMessageId.mlsDiagId()}"
                }
                MlsOutgoingCommitResult.ProviderPending(waiting.envelope)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            log.e {
                "[MLS-DIAG] native provider flush threw " +
                    "code=${error.mlsFailureCode().value} client=${clientMessageId.mlsDiagId()}"
            }
            if (confirmPending(waiting.envelope)) {
                log.w {
                    "[MLS-DIAG] confirm recovered a provider flush exception " +
                        "code=${MlsFailureCode.ProviderUnavailable.value} client=${clientMessageId.mlsDiagId()}"
                }
                pending.remove(clientMessageId)
                rememberReady(clientMessageId, waiting.envelope, waiting.kind, waiting.replyToId)
                MlsOutgoingCommitResult.Committed(waiting.envelope)
            } else {
                log.e {
                    "[MLS-DIAG] provider flush exception was not confirmed " +
                        "code=${MlsFailureCode.ProviderUnavailable.value} client=${clientMessageId.mlsDiagId()}"
                }
                MlsOutgoingCommitResult.ProviderPending(waiting.envelope)
            }
        }
    }

    /** A successful native flush may race cancellation/adapter cleanup; the durable status-2 fence wins. */
    private suspend fun confirmPending(envelope: MlsOutboxEnvelope): Boolean {
        val groupId = envelope.copyGroupId()
        val serializedGroupState = envelope.copySerializedGroupState()
        return try {
            try {
                native.confirmCommitted(groupId, serializedGroupState)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
        } finally {
            groupId.fill(0)
            serializedGroupState.fill(0)
        }
    }

    private fun expectedPlaintextClear(plaintext: ByteArray) {
        plaintext.fill(0)
    }

    private data class PendingProviderCommit(
        val operationId: String,
        val envelope: MlsOutboxEnvelope,
        val kind: String,
        val replyToId: String?,
    )

    private data class SubmissionAuthorization(
        val envelope: MlsOutboxEnvelope,
        val kind: String,
        val replyToId: String?,
        val confirmBeforeSubmit: Boolean,
    )
}
