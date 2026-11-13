@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.LocalTransactions

/** The three protocol effects plus the recovery-fence deletion used by a repaired receive. */
internal enum class MlsAtomicCommitPart {
    GroupState,
    CanonicalMessage,
    DedupeMarker,
    /** Journal removal is part of a recovered commit, not a new protocol effect. */
    Journal,
}

/** Typed write refusals; no database exception or SQL detail crosses the MLS boundary. */
internal sealed interface MlsAtomicCommitWriteRefusal {
    data object AlreadyExists : MlsAtomicCommitWriteRefusal
    data object ConstraintViolation : MlsAtomicCommitWriteRefusal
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
}

/** Result of the P03-028 lookup performed before a second group-state mutation. */
internal sealed interface MlsIncomingDedupeLookup {
    data object Missing : MlsIncomingDedupeLookup
    data class Existing(val canonicalMessage: MlsCanonicalMessageRecord) : MlsIncomingDedupeLookup
    data class Refused(val reason: MlsAtomicCommitWriteRefusal) : MlsIncomingDedupeLookup
}

/** Copy-owning serialized group state passed to the transaction writer. */
internal class MlsSerializedGroupState(bytes: ByteArray) {
    private val content = bytes.copyOf()

    val size: Int get() = content.size

    fun copyBytes(): ByteArray = content.copyOf()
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
}

/** One input to the all-or-nothing local commit. */
internal class MlsAtomicCommitRequest(
    val localDeviceId: String,
    val groupId: ByteArray,
    val serializedGroupState: MlsSerializedGroupState,
    val canonicalMessage: MlsCanonicalMessageRecord,
    val dedupeMarker: MlsDedupeMarker,
) {
    private val group = groupId.copyOf()

    fun copyGroupId(): ByteArray = group.copyOf()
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
 * The optional [journal] is used only by the P03-030 recovery path; ordinary receives keep the
 * original three-effect transaction until the native provider adapter supplies the prepare call.
 * P03-039 still provides outbox integration.
 */
internal class MlsAtomicCommitCoordinator(
    private val groupState: MlsGroupStateStorage,
    private val transactions: LocalTransactions,
    private val store: MlsAtomicCommitStore,
    private val journal: MlsCommitJournalStore? = null,
) {

    /**
     * Looks up the canonical incoming identity before opening the write transaction. The lookup and
     * the missing-marker commit share one process-scoped group admission, so a concurrent replay
     * cannot pass the lookup while the first receive is still committing.
     *
     * [request.serializedGroupState] is the candidate post-receive state. It is not durable until
     * this method returns [MlsAtomicCommitResult.Applied]. A process/replay refusal therefore cannot
     * leave a second sender-ratchet or group-state mutation behind in the app database.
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
     * Repairs application effects after the provider is already at the recorded post-state.
     *
     * The journal row is deleted inside the same Room transaction as group state, event, and
     * dedupe. If this transaction is interrupted, Room rolls all four effects back and the journal
     * remains available for the next startup recovery pass.
     */
    suspend fun commitRecoveredReceive(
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
                    MlsIncomingDedupeLookup.Missing -> commitInsideAdmission(this, request, journalKey)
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
    if (localDeviceId.isBlank() || MlsGroupStateAddress.key(localDeviceId, groupId) == null) {
        return MlsAtomicCommitRefusal.InvalidInput
    }
    if (serializedGroupState.size == 0) return MlsAtomicCommitRefusal.InvalidInput
    if (canonicalMessage.conversationId.isBlank() ||
        canonicalMessage.canonicalId.isBlank() ||
        canonicalMessage.eventKind.isBlank() ||
        canonicalMessage.epoch < 0L ||
        !canonicalMessage.copyGroupId().contentEquals(groupId)
    ) {
        return MlsAtomicCommitRefusal.InvalidInput
    }
    if (dedupeMarker.canonicalId != canonicalMessage.canonicalId ||
        !dedupeMarker.copyGroupId().contentEquals(groupId) ||
        dedupeMarker.copyDigest().size != 32
    ) {
        return MlsAtomicCommitRefusal.InvalidInput
    }
    if (canonicalMessage.copyCiphertext().isEmpty()) return MlsAtomicCommitRefusal.InvalidInput
    return null
}
