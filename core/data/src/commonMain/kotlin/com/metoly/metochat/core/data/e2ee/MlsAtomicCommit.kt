@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.data.message.MlsOutboxEnvelope
import com.metoly.metochat.core.data.message.OutboxRecord
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.entity.OutboxEntity

/** The protocol effects plus recovery-fence and outgoing-outbox effects. */
internal enum class MlsAtomicCommitPart {
    GroupState,
    CanonicalMessage,
    DedupeMarker,
    Outbox,
    /** Journal removal is part of a recovered commit, not a new protocol effect. */
    Journal,
}

/** Typed write refusals; no database exception or SQL detail crosses the MLS boundary. */
internal sealed interface MlsAtomicCommitWriteRefusal {
    data object AlreadyExists : MlsAtomicCommitWriteRefusal
    data object ConstraintViolation : MlsAtomicCommitWriteRefusal
    data object OwnerChanged : MlsAtomicCommitWriteRefusal
    data class GroupState(val reason: MlsStorageRefusal) : MlsAtomicCommitWriteRefusal
    data object Unavailable : MlsAtomicCommitWriteRefusal
}

/** A single part writer result. A refusal aborts the enclosing transaction. */
internal sealed interface MlsAtomicCommitWriteResult {
    data object Applied : MlsAtomicCommitWriteResult
    data class Refused(val reason: MlsAtomicCommitWriteRefusal) : MlsAtomicCommitWriteResult
}

/** Reasons returned by the all-or-nothing commit coordinator. */
internal sealed interface MlsAtomicCommitRefusal {
    data object InvalidInput : MlsAtomicCommitRefusal
    data class GroupState(val reason: MlsStorageRefusal) : MlsAtomicCommitRefusal
    data class Write(
        val part: MlsAtomicCommitPart,
        val reason: MlsAtomicCommitWriteRefusal,
    ) : MlsAtomicCommitRefusal
}

internal sealed interface MlsAtomicCommitResult {
    data object Applied : MlsAtomicCommitResult
    data class Replayed(val canonicalMessage: MlsCanonicalMessageRecord) : MlsAtomicCommitResult
    data class Refused(val reason: MlsAtomicCommitRefusal) : MlsAtomicCommitResult
}

/**
 * Result of an incoming application receive after the durable commit gate.
 *
 * Plaintext is released only for [Released], and only after the state, canonical ciphertext/AAD,
 * and dedupe marker have committed together. Replays and refusals deliberately carry no plaintext
 * release path.
 */
internal sealed interface MlsIncomingReceiveResult<out T> {
    data class Released<T>(val value: T) : MlsIncomingReceiveResult<T>
    data class Replayed(val canonicalMessage: MlsCanonicalMessageRecord) : MlsIncomingReceiveResult<Nothing>
    data class Refused(val reason: MlsAtomicCommitRefusal) : MlsIncomingReceiveResult<Nothing>

    /** Recovery has not authorized this process; no provider or plaintext work may be released. */
    data object RecoveryNotReady : MlsIncomingReceiveResult<Nothing>
}

/** Result of the P03-028 lookup performed before a second group-state mutation. */
internal sealed interface MlsIncomingDedupeLookup {
    data object Missing : MlsIncomingDedupeLookup
    data class Existing(val canonicalMessage: MlsCanonicalMessageRecord) : MlsIncomingDedupeLookup
    data class Refused(val reason: MlsAtomicCommitWriteRefusal) : MlsIncomingDedupeLookup
}

/**
 * Copy-owning provider payload. Legacy direct commits may contain a full serialized group state;
 * provider-backed receive/recovery carries only the authenticated fence checkpoint and never sends it
 * to the application group-state writer.
 */
internal class MlsSerializedGroupState(bytes: ByteArray) {
    private val content = bytes.copyOf()

    val size: Int get() = content.size

    fun copyBytes(): ByteArray = content.copyOf()

    fun clear() {
        content.fill(0)
    }
}

/**
 * Canonical encrypted message/event row.
 *
 * Only authenticated ciphertext and authenticated-data bytes cross this contract. There is no
 * plaintext field. The group ID is copied into the record so a writer cannot accidentally commit a
 * message under a different mutable group scope.
 */
internal class MlsCanonicalMessageRecord(
    val conversationId: String,
    val canonicalId: String,
    val eventKind: String,
    val epoch: Long,
    groupId: ByteArray,
    ciphertext: ByteArray,
    authenticatedData: ByteArray,
) {
    private val group = groupId.copyOf()
    private val sealed = ciphertext.copyOf()
    private val aad = authenticatedData.copyOf()

    fun copyGroupId(): ByteArray = group.copyOf()

    fun copyCiphertext(): ByteArray = sealed.copyOf()

    fun copyAuthenticatedData(): ByteArray = aad.copyOf()

    fun clear() {
        group.fill(0)
        sealed.fill(0)
        aad.fill(0)
    }
}

/** Durable idempotency marker for the exact canonical ciphertext/event identity. */
internal class MlsDedupeMarker(
    val canonicalId: String,
    groupId: ByteArray,
    digest: ByteArray,
) {
    private val group = groupId.copyOf()
    private val contentDigest = digest.copyOf()

    fun copyGroupId(): ByteArray = group.copyOf()

    fun copyDigest(): ByteArray = contentDigest.copyOf()

    fun clear() {
        group.fill(0)
        contentDigest.fill(0)
    }
}

/** One input to the all-or-nothing local commit. */
internal class MlsAtomicCommitRequest(
    val localDeviceId: String,
    groupId: ByteArray,
    val serializedGroupState: MlsSerializedGroupState,
    val canonicalMessage: MlsCanonicalMessageRecord,
    val dedupeMarker: MlsDedupeMarker,
) {
    private val group = groupId.copyOf()

    fun copyGroupId(): ByteArray = group.copyOf()

    fun clear() {
        group.fill(0)
        serializedGroupState.clear()
        canonicalMessage.clear()
        dedupeMarker.clear()
    }
}

/**
 * Candidate outgoing state and the identifiers that must be carried by its durable outbox row.
 *
 * The serialized MLS message is copied into [MlsOutboxEnvelope] before the write. A caller may
 * provide a record that already carries the same envelope when resuming an operation; a different
 * envelope under the same client id is refused rather than re-encrypted. The native adapter must
 * treat [serializedGroupState] as a candidate and must not flush an advanced provider snapshot
 * independently before this boundary returns [MlsAtomicCommitResult.Applied].
 */
internal class MlsAtomicOutgoingRequest(
    val localDeviceId: String,
    groupId: ByteArray,
    val serializedGroupState: MlsSerializedGroupState,
    val conversationId: String,
    val clientMessageId: String,
    val epoch: Long,
    serializedMessage: ByteArray,
    authenticatedData: ByteArray,
    /** Exact Base64url MlsTransportEnvelope retained for network retries. */
    val transport: String,
    /** SHA-256 of [serializedMessage], supplied by the native candidate and persisted with it. */
    serializedMessageDigest: ByteArray = ByteArray(0),
) {
    private val group = groupId.copyOf()
    private val message = serializedMessage.copyOf()
    private val aad = authenticatedData.copyOf()
    private val digest = serializedMessageDigest.copyOf()

    fun copyGroupId(): ByteArray = group.copyOf()

    fun copySerializedMessage(): ByteArray = message.copyOf()

    fun copyAuthenticatedData(): ByteArray = aad.copyOf()

    fun copySerializedMessageDigest(): ByteArray = digest.copyOf()

    /** Clears the coordinator-owned working copies after the transaction boundary returns. */
    fun clear() {
        group.fill(0)
        message.fill(0)
        aad.fill(0)
        digest.fill(0)
        serializedGroupState.clear()
    }
}

/** A pre-sealed outbox entity waiting to be inserted by the caller's outer Room transaction. */
internal class MlsPreparedOutboxWrite(
    val ownerId: String,
    val generation: Long,
    val entity: OutboxEntity,
    /** Exact row inspected before sealing; null means that client id was absent. */
    val expectedEntity: OutboxEntity? = null,
)

/**
 * Transaction-aware writer boundary for the encrypted outgoing outbox.
 *
 * [withPreparedAtomicCommit] holds the outbox writer's write admission while it seals the payload
 * and while the caller opens its outer [LocalTransactions.write]. This prevents an ordinary queued
 * save from overtaking the MLS commit. The callback must call [writePreparedWithinTransaction]
 * inside that one transaction; the implementation must not open a nested transaction.
 */
internal interface MlsAtomicOutboxWriter {
    suspend fun <T> withPreparedAtomicCommit(
        record: OutboxRecord,
        block: suspend (MlsPreparedOutboxWrite) -> T,
    ): T?

    suspend fun writePreparedWithinTransaction(
        prepared: MlsPreparedOutboxWrite,
    ): MlsAtomicCommitWriteResult
}

/**
 * Transaction-aware writer boundary for the three local effects.
 *
 * Implementations must use the supplied [MlsGroupStateAccess] and the Room DAOs directly; they must
 * not open a second transaction. Every method is called inside the one [LocalTransactions.write]
 * block owned by [MlsAtomicCommitCoordinator]. A returned refusal is converted into an internal
 * abort so the transaction rolls back all earlier parts.
 */
internal interface MlsAtomicCommitStore {

    suspend fun writeGroupState(
        access: MlsGroupStateAccess,
        state: MlsSerializedGroupState,
    ): MlsAtomicCommitWriteResult

    suspend fun writeCanonicalMessage(
        message: MlsCanonicalMessageRecord,
    ): MlsAtomicCommitWriteResult

    suspend fun writeDedupeMarker(
        marker: MlsDedupeMarker,
    ): MlsAtomicCommitWriteResult

    /** Looks up an already committed canonical event without mutating group state. */
    suspend fun lookupDedupe(request: MlsAtomicCommitRequest): MlsIncomingDedupeLookup =
        MlsIncomingDedupeLookup.Missing
}

/**
 * Couples one mutable group admission with one local transaction containing state, message/event,
 * and dedupe writes.
 *
 * This is the P03-027 boundary plus the P03-028 canonical replay gate, not a complete OpenMLS
 * adapter or a server commit. Network delivery must begin only after [MlsAtomicCommitResult.Applied]
 * is returned; a replay returns [MlsAtomicCommitResult.Replayed] without a state transaction.
 * The optional [journal] is used by the P03-030 recovery path. Provider-backed recovery writes only
 * the canonical event/dedupe pair and removes the journal because the native provider already owns
 * the complete OpenMLS mutation; the legacy direct path retains its protected group-state write.
 *
 * [commitOutgoing] is the P03-039 send boundary. It uses the same group admission and outer
 * [LocalTransactions.write] for the candidate post-operation state and the encrypted outbox row.
 * It performs no network I/O; a caller may submit only after [MlsAtomicCommitResult.Applied].
 */
internal class MlsAtomicCommitCoordinator(
    private val groupState: MlsGroupStateStorage,
    private val transactions: LocalTransactions,
    private val store: MlsAtomicCommitStore,
    private val journal: MlsCommitJournalStore? = null,
    private val outbox: MlsAtomicOutboxWriter? = null,
) {

    /**
     * Looks up the canonical incoming identity before opening the write transaction. The lookup and
     * the missing-marker commit share one process-scoped group admission, so a concurrent replay
     * cannot pass the lookup while the first receive is still committing.
     *
     * [request.serializedGroupState] is the candidate post-receive state/checkpoint. It is not
     * durable until this method returns [MlsAtomicCommitResult.Applied]. A process/replay refusal
     * therefore cannot leave a second sender-ratchet or group-state mutation behind in the app
     * database.
     */
    suspend fun commitAcceptedReceive(request: MlsAtomicCommitRequest): MlsAtomicCommitResult {
        request.invalidReason()?.let { return MlsAtomicCommitResult.Refused(it) }
        return when (
            val admitted = groupState.withExclusiveOperation(request.localDeviceId, request.copyGroupId()) {
                when (val lookup = store.lookupDedupe(request)) {
                    MlsIncomingDedupeLookup.Missing -> commitInsideAdmission(this, request)
                    is MlsIncomingDedupeLookup.Existing ->
                        MlsAtomicCommitResult.Replayed(lookup.canonicalMessage)
                    is MlsIncomingDedupeLookup.Refused ->
                        MlsAtomicCommitResult.Refused(
                            MlsAtomicCommitRefusal.Write(
                                MlsAtomicCommitPart.DedupeMarker,
                                lookup.reason,
                            ),
                        )
                }
            }
        ) {
            is MlsGroupOperationResult.Completed -> admitted.value
            is MlsGroupOperationResult.Refused ->
                MlsAtomicCommitResult.Refused(MlsAtomicCommitRefusal.GroupState(admitted.reason))
        }
    }

    /**
     * Commits one outgoing MLS state advance and its encrypted retry payload together.
     *
     * The exact serialized message is added to [record]'s delivery payload before the outbox
     * writer seals it. Sealing is allowed before the SQL transaction because it has no durable side
     * effect; the prepared entity is inserted only by [writePreparedWithinTransaction] inside the
     * same transaction as [MlsAtomicCommitStore.writeGroupState]. A refusal or a Room exception
     * therefore rolls back both effects. This method intentionally returns before any network call.
     */
    suspend fun commitOutgoing(
        request: MlsAtomicOutgoingRequest,
        record: OutboxRecord,
    ): MlsAtomicCommitResult {
        request.invalidReason(record)?.let { return MlsAtomicCommitResult.Refused(it) }
        val writer = outbox
            ?: return MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Outbox,
                    MlsAtomicCommitWriteRefusal.Unavailable,
                ),
            )
        val existing = record.delivery.mlsEnvelope
        // The coordinator and the outbox envelope both copy these fields at their boundaries. Keep
        // the coordinator-owned working copies only for the duration of this method, then clear
        // them even when sealing, admission, or Room aborts before the transaction opens.
        val groupId = request.copyGroupId()
        val message = request.copySerializedMessage()
        val authenticatedData = request.copyAuthenticatedData()
        val messageDigest = request.copySerializedMessageDigest()
        val serializedGroupState = request.serializedGroupState.copyBytes()
        try {
            if (existing != null && !existing.matches(
                    expectedGroupId = groupId,
                    expectedEpoch = request.epoch,
                    expectedMessage = message,
                    expectedAuthenticatedData = authenticatedData,
                    expectedTransport = request.transport,
                    expectedSerializedGroupState = serializedGroupState,
                    expectedClientMessageId = request.clientMessageId,
                    expectedMessageDigest = messageDigest,
                )
            ) {
                return MlsAtomicCommitResult.Refused(
                    MlsAtomicCommitRefusal.Write(
                        MlsAtomicCommitPart.Outbox,
                        MlsAtomicCommitWriteRefusal.ConstraintViolation,
                    ),
                )
            }
            val durableRecord = if (existing == null) {
                record.copy(
                    delivery = record.delivery.copy(
                        mlsEnvelope = MlsOutboxEnvelope(
                            groupId,
                            request.epoch,
                            message,
                            authenticatedData,
                            request.transport,
                            request.clientMessageId,
                            messageDigest,
                            serializedGroupState,
                        ),
                    ),
                )
            } else {
                record
            }

            return when (
                val admitted = groupState.withExclusiveOperation(request.localDeviceId, groupId) {
                    val committed = writer.withPreparedAtomicCommit(durableRecord) { prepared ->
                        try {
                            transactions.write {
                                writeOrAbort(MlsAtomicCommitPart.GroupState) {
                                    store.writeGroupState(this, request.serializedGroupState)
                                }
                                writeOutboxOrAbort(writer, prepared)
                                MlsAtomicCommitResult.Applied
                            }
                        } catch (aborted: AtomicCommitAbort) {
                            MlsAtomicCommitResult.Refused(aborted.reason)
                        }
                    }
                    committed ?: MlsAtomicCommitResult.Refused(
                        MlsAtomicCommitRefusal.Write(
                            MlsAtomicCommitPart.Outbox,
                            MlsAtomicCommitWriteRefusal.Unavailable,
                        ),
                    )
                }
            ) {
                is MlsGroupOperationResult.Completed -> admitted.value
                is MlsGroupOperationResult.Refused ->
                    MlsAtomicCommitResult.Refused(MlsAtomicCommitRefusal.GroupState(admitted.reason))
            }
        } finally {
            groupId.fill(0)
            message.fill(0)
            authenticatedData.fill(0)
            messageDigest.fill(0)
            serializedGroupState.fill(0)
        }
    }

    /**
     * Repairs application effects after the provider is already at the recorded post-state.
     *
     * This compatibility name now uses the provider-backed path below. It never writes the
     * checkpoint in [request.serializedGroupState] into the app's group-state row: that checkpoint
     * is a fence marker, not a second OpenMLS snapshot.
     */
    suspend fun commitRecoveredReceive(
        request: MlsAtomicCommitRequest,
        journalKey: MlsCommitJournalKey,
    ): MlsAtomicCommitResult = commitProviderBackedReceive(request, journalKey)

    /**
     * Repairs only the application effects after the native provider has already committed its
     * complete OpenMLS mutation. The checkpoint in [request.serializedGroupState] is intentionally
     * not passed to [MlsAtomicCommitStore.writeGroupState]: it is a fence marker, not a second
     * OpenMLS snapshot. Group/provider state is owned by the native storage bridge.
     */
    suspend fun commitProviderBackedReceive(
        request: MlsAtomicCommitRequest,
        journalKey: MlsCommitJournalKey,
    ): MlsAtomicCommitResult {
        val journalStore = journal
            ?: return MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Journal,
                    MlsAtomicCommitWriteRefusal.Unavailable,
                ),
            )
        request.invalidReason()?.let { return MlsAtomicCommitResult.Refused(it) }
        return when (
            val admitted = groupState.withExclusiveOperation(request.localDeviceId, request.copyGroupId()) {
                when (val lookup = store.lookupDedupe(request)) {
                    MlsIncomingDedupeLookup.Missing -> commitProviderBackedInsideAdmission(request, journalStore, journalKey)
                    is MlsIncomingDedupeLookup.Existing -> try {
                        transactions.write {
                            deleteJournalOrAbort(journalStore, journalKey)
                            MlsAtomicCommitResult.Replayed(lookup.canonicalMessage)
                        }
                    } catch (aborted: AtomicCommitAbort) {
                        MlsAtomicCommitResult.Refused(aborted.reason)
                    }
                    is MlsIncomingDedupeLookup.Refused ->
                        MlsAtomicCommitResult.Refused(
                            MlsAtomicCommitRefusal.Write(
                                MlsAtomicCommitPart.DedupeMarker,
                                lookup.reason,
                            ),
                        )
                }
            }
        ) {
            is MlsGroupOperationResult.Completed -> admitted.value
            is MlsGroupOperationResult.Refused ->
                MlsAtomicCommitResult.Refused(MlsAtomicCommitRefusal.GroupState(admitted.reason))
        }
    }

    /**
     * Compatibility name for callers that already use the P03-027/P03-028 coordinator directly.
     * New incoming processing must use [commitAcceptedReceive] or the release-gated overload below.
     */
    suspend fun commit(request: MlsAtomicCommitRequest): MlsAtomicCommitResult =
        commitAcceptedReceive(request)

    private suspend fun commitProviderBackedInsideAdmission(
        request: MlsAtomicCommitRequest,
        journalStore: MlsCommitJournalStore,
        journalKey: MlsCommitJournalKey,
    ): MlsAtomicCommitResult = try {
        transactions.write {
            // The native provider has already persisted the complete mutation. Only the canonical
            // event, dedupe marker, and journal deletion belong in this Room transaction.
            writeOrAbort(MlsAtomicCommitPart.CanonicalMessage) {
                store.writeCanonicalMessage(request.canonicalMessage)
            }
            writeOrAbort(MlsAtomicCommitPart.DedupeMarker) {
                store.writeDedupeMarker(request.dedupeMarker)
            }
            deleteJournalOrAbort(journalStore, journalKey)
            MlsAtomicCommitResult.Applied
        }
    } catch (aborted: AtomicCommitAbort) {
        MlsAtomicCommitResult.Refused(aborted.reason)
    }

    /**
     * Couples durable receive acceptance to application plaintext release.
     *
     * The MLS adapter may process/decrypt into [plaintext] before calling this method, but the
     * caller's release callback runs only after [commitAcceptedReceive] has durably committed all
     * three effects. The byte array is cleared on success, replay, refusal, cancellation, or any
     * transaction failure; no plaintext is persisted by this coordinator.
     */
    suspend fun <T> commitAcceptedReceiveAndRelease(
        request: MlsAtomicCommitRequest,
        plaintext: ByteArray,
        release: suspend (ByteArray) -> T,
    ): MlsIncomingReceiveResult<T> {
        val committed = try {
            commitAcceptedReceive(request)
        } catch (failure: Throwable) {
            plaintext.fill(0)
            throw failure
        }
        return when (committed) {
            MlsAtomicCommitResult.Applied -> try {
                MlsIncomingReceiveResult.Released(release(plaintext))
            } finally {
                plaintext.fill(0)
            }
            is MlsAtomicCommitResult.Replayed -> {
                plaintext.fill(0)
                MlsIncomingReceiveResult.Replayed(committed.canonicalMessage)
            }
            is MlsAtomicCommitResult.Refused -> {
                plaintext.fill(0)
                MlsIncomingReceiveResult.Refused(committed.reason)
            }
        }
    }

    /**
     * Completes the atomic write while the caller already owns the process-scoped group admission.
     * This is only reached after the canonical incoming identity was found missing.
     */
    private suspend fun commitInsideAdmission(
        access: MlsGroupStateAccess,
        request: MlsAtomicCommitRequest,
        journalKey: MlsCommitJournalKey? = null,
    ): MlsAtomicCommitResult {
        request.invalidReason()?.let { return MlsAtomicCommitResult.Refused(it) }
        return try {
            val result: MlsAtomicCommitResult = transactions.write {
                writeOrAbort(MlsAtomicCommitPart.GroupState) {
                    store.writeGroupState(access, request.serializedGroupState)
                }
                writeOrAbort(MlsAtomicCommitPart.CanonicalMessage) {
                    store.writeCanonicalMessage(request.canonicalMessage)
                }
                writeOrAbort(MlsAtomicCommitPart.DedupeMarker) {
                    store.writeDedupeMarker(request.dedupeMarker)
                }
                journalKey?.let { key ->
                    val journalStore = journal
                        ?: throw AtomicCommitAbort(
                            MlsAtomicCommitRefusal.Write(
                                MlsAtomicCommitPart.Journal,
                                MlsAtomicCommitWriteRefusal.Unavailable,
                            ),
                        )
                    deleteJournalOrAbort(journalStore, key)
                }
                MlsAtomicCommitResult.Applied
            }
            if (result is MlsAtomicCommitResult.Applied) {
                // Group-state replacement is a protected-record replacement. Preserve the
                // existing SQLite/WAL hygiene boundary only after the three writes commit.
                transactions.checkpointAfterProtectedDelete()
            }
            result
        } catch (aborted: AtomicCommitAbort) {
            MlsAtomicCommitResult.Refused(aborted.reason)
        }
    }

    private suspend fun writeOrAbort(
        part: MlsAtomicCommitPart,
        write: suspend () -> MlsAtomicCommitWriteResult,
    ) {
        when (val result = write()) {
            MlsAtomicCommitWriteResult.Applied -> Unit
            is MlsAtomicCommitWriteResult.Refused ->
                throw AtomicCommitAbort(MlsAtomicCommitRefusal.Write(part, result.reason))
        }
    }

    private suspend fun writeOutboxOrAbort(
        writer: MlsAtomicOutboxWriter,
        prepared: MlsPreparedOutboxWrite,
    ) {
        when (val result = writer.writePreparedWithinTransaction(prepared)) {
            MlsAtomicCommitWriteResult.Applied -> Unit
            is MlsAtomicCommitWriteResult.Refused ->
                throw AtomicCommitAbort(
                    MlsAtomicCommitRefusal.Write(MlsAtomicCommitPart.Outbox, result.reason),
                )
        }
    }

    private suspend fun deleteJournalOrAbort(
        journalStore: MlsCommitJournalStore,
        key: MlsCommitJournalKey,
    ) {
        when (journalStore.delete(key)) {
            MlsJournalMutation.Applied -> Unit
            else -> throw AtomicCommitAbort(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Journal,
                    MlsAtomicCommitWriteRefusal.Unavailable,
                ),
            )
        }
    }

    private class AtomicCommitAbort(
        val reason: MlsAtomicCommitRefusal,
    ) : RuntimeException()
}

internal fun MlsAtomicCommitRequest.invalidReason(): MlsAtomicCommitRefusal? {
    val groupId = copyGroupId()
    val messageGroupId = canonicalMessage.copyGroupId()
    val markerGroupId = dedupeMarker.copyGroupId()
    val digest = dedupeMarker.copyDigest()
    val ciphertext = canonicalMessage.copyCiphertext()
    return try {
        if (localDeviceId.isBlank() || MlsGroupStateAddress.key(localDeviceId, groupId) == null) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        if (serializedGroupState.size == 0) return MlsAtomicCommitRefusal.InvalidInput
        if (canonicalMessage.conversationId.isBlank() ||
            canonicalMessage.canonicalId.isBlank() ||
            canonicalMessage.eventKind.isBlank() ||
            canonicalMessage.epoch < 0L ||
            !messageGroupId.contentEquals(groupId)
        ) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        if (dedupeMarker.canonicalId != canonicalMessage.canonicalId ||
            !markerGroupId.contentEquals(groupId) ||
            digest.size != 32
        ) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        if (ciphertext.isEmpty()) return MlsAtomicCommitRefusal.InvalidInput
        null
    } finally {
        groupId.fill(0)
        messageGroupId.fill(0)
        markerGroupId.fill(0)
        digest.fill(0)
        ciphertext.fill(0)
    }
}

internal fun MlsAtomicOutgoingRequest.invalidReason(record: OutboxRecord): MlsAtomicCommitRefusal? {
    val groupId = copyGroupId()
    val message = copySerializedMessage()
    val authenticatedData = copyAuthenticatedData()
    val messageDigest = copySerializedMessageDigest()
    val calculatedMessageDigest = MlsTransportEnvelope.serializedMessageDigest(message)
    val candidateFence = serializedGroupState.copyBytes()
    return try {
        if (localDeviceId.isBlank() || MlsGroupStateAddress.key(localDeviceId, groupId) == null) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        if (conversationId.isBlank() || clientMessageId.isBlank() || epoch < 0L || transport.isBlank()) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        if (messageDigest.size != 32 || !messageDigest.contentEquals(calculatedMessageDigest)) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        if (candidateFence.size != 34 || candidateFence[0] != 1.toByte() || candidateFence[1] != 2.toByte()) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        if (message.isEmpty() || authenticatedData.isEmpty() ||
            record.message.conversationId.value != conversationId ||
            record.message.clientId.value != clientMessageId
        ) {
            return MlsAtomicCommitRefusal.InvalidInput
        }
        val existing = record.delivery.mlsEnvelope
        if (existing != null && !existing.matches(
                expectedGroupId = groupId,
                expectedEpoch = epoch,
                expectedMessage = message,
                expectedAuthenticatedData = authenticatedData,
                expectedTransport = transport,
                expectedSerializedGroupState = candidateFence,
                expectedClientMessageId = clientMessageId,
                expectedMessageDigest = messageDigest,
            )
        ) {
            return MlsAtomicCommitRefusal.Write(
                MlsAtomicCommitPart.Outbox,
                MlsAtomicCommitWriteRefusal.ConstraintViolation,
            )
        }
        null
    } finally {
        groupId.fill(0)
        message.fill(0)
        authenticatedData.fill(0)
        messageDigest.fill(0)
        calculatedMessageDigest.fill(0)
        candidateFence.fill(0)
    }
}
