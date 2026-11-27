@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/** Wire values stored in the durable receive journal. Unknown values are never recovered. */
internal object MlsCommitJournalPhase {
    const val PREPARED: String = "prepared"
    const val PROVIDER_APPLIED: String = "provider_applied"
}

/** The authenticated local identity of one journaled receive operation. */
internal class MlsCommitJournalKey(
    val localDeviceId: String,
    groupId: ByteArray,
    val canonicalId: String,
) {
    private val group = groupId.copyOf()

    fun copyGroupId(): ByteArray = group.copyOf()
}

/**
 * Copy-owning journal payload shared by the data layer and the Room adapter.
 *
 * The payload is intentionally enough to repair application rows, but not enough to decrypt a
 * message: it contains ciphertext/AAD and the authenticated event digest only. The provider's
 * current authenticated receive-fence checkpoint is supplied by [MlsProviderStateReader] during
 * recovery; this journal never creates or writes a second MLS state snapshot.
 */
internal class MlsCommitJournalEntry(
    key: MlsCommitJournalKey,
    val conversationId: String,
    val eventKind: String,
    val epoch: Long,
    ciphertext: ByteArray,
    authenticatedData: ByteArray,
    contentDigest: ByteArray,
    preStateDigest: ByteArray,
    postStateDigest: ByteArray,
    val phase: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
) {
    val key: MlsCommitJournalKey = MlsCommitJournalKey(
        localDeviceId = key.localDeviceId,
        groupId = key.copyGroupId(),
        canonicalId = key.canonicalId,
    )
    private val sealed = ciphertext.copyOf()
    private val aad = authenticatedData.copyOf()
    private val digest = contentDigest.copyOf()
    private val preState = preStateDigest.copyOf()
    private val postState = postStateDigest.copyOf()

    fun copyCiphertext(): ByteArray = sealed.copyOf()

    fun copyAuthenticatedData(): ByteArray = aad.copyOf()

    fun copyContentDigest(): ByteArray = digest.copyOf()

    fun copyPreStateDigest(): ByteArray = preState.copyOf()

    fun copyPostStateDigest(): ByteArray = postState.copyOf()
}

/** Typed outcome of a journal row mutation; SQL errors never cross the recovery boundary. */
internal sealed interface MlsJournalMutation {
    data object Applied : MlsJournalMutation
    data object AlreadyExists : MlsJournalMutation
    data object Conflict : MlsJournalMutation
    data object Missing : MlsJournalMutation
    data object InvalidInput : MlsJournalMutation
    data object Unavailable : MlsJournalMutation
}

/**
 * Durable receive-journal port. Implementations must use the authenticated owner internally; no
 * caller-supplied owner string is accepted by this API.
 */
internal interface MlsCommitJournalStore {
    suspend fun prepare(entry: MlsCommitJournalEntry): MlsJournalMutation

    suspend fun markProviderApplied(
        key: MlsCommitJournalKey,
        observedPostStateDigest: ByteArray,
        updatedAtMillis: Long,
    ): MlsJournalMutation

    suspend fun pending(): MlsJournalPending

    /** Idempotent: deleting an already absent row is an applied no-op. */
    suspend fun delete(key: MlsCommitJournalKey): MlsJournalMutation
}

/** Typed read result: an unavailable journal is never confused with an empty journal. */
internal sealed interface MlsJournalPending {
    data class Available(val entries: List<MlsCommitJournalEntry>) : MlsJournalPending
    data object Unavailable : MlsJournalPending
}

/** Authenticated provider checkpoint read from the external OpenMLS/provider store during recovery. */
internal sealed interface MlsProviderStateRead {
    /** The digest must be calculated over the authenticated provider checkpoint returned here. */
    class Available(checkpoint: ByteArray, stateDigest: ByteArray) : MlsProviderStateRead {
        /** A fence checkpoint only; never pass this to the application group-state writer. */
        val checkpoint: MlsSerializedGroupState = MlsSerializedGroupState(checkpoint)
        private val digest = stateDigest.copyOf()

        fun copyStateDigest(): ByteArray = digest.copyOf()
    }

    /** The provider has no checkpoint for this address; recovery cannot safely guess what happened. */
    data object Missing : MlsProviderStateRead

    /** The provider could not authenticate/read the address; the journal must remain for retry. */
    data object Unavailable : MlsProviderStateRead
}

/** The reason a durable journal is retained instead of being guessed away. */
internal sealed interface MlsRecoveryBlockReason {
    data object ProviderUnavailable : MlsRecoveryBlockReason
    data object ProviderStateMissing : MlsRecoveryBlockReason
    data object ProviderStateDiverged : MlsRecoveryBlockReason
    /** The observed pre-state does not rule out another in-flight provider operation. */
    data object ProviderPreStateUnproven : MlsRecoveryBlockReason
    data object ProviderRolledBackAfterApply : MlsRecoveryBlockReason
    data object InvalidJournalPhase : MlsRecoveryBlockReason
    data object JournalUnavailable : MlsRecoveryBlockReason
    data object AtomicCommitRefused : MlsRecoveryBlockReason
}

internal sealed interface MlsRecoveryOutcome {
    data class Recovered(val key: MlsCommitJournalKey) : MlsRecoveryOutcome
    data class RolledBack(val key: MlsCommitJournalKey) : MlsRecoveryOutcome
    data class Blocked(val key: MlsCommitJournalKey, val reason: MlsRecoveryBlockReason) : MlsRecoveryOutcome
}

internal sealed interface MlsRecoveryRun {
    data class Completed(val outcomes: List<MlsRecoveryOutcome>) : MlsRecoveryRun
    data object JournalUnavailable : MlsRecoveryRun
}

internal sealed interface MlsProviderApplyResult {
    class Applied(postStateDigest: ByteArray) : MlsProviderApplyResult {
        private val digest = postStateDigest.copyOf()

        fun copyPostStateDigest(): ByteArray = digest.copyOf()
    }

    data object Refused : MlsProviderApplyResult
}

internal sealed interface MlsJournaledReceiveResult {
    data class Completed(val result: MlsAtomicCommitResult) : MlsJournaledReceiveResult
    data object ProviderRefused : MlsJournaledReceiveResult
    data object ProviderFailed : MlsJournaledReceiveResult
    data object JournalAlreadyExists : MlsJournaledReceiveResult
    data class JournalRefused(val reason: MlsJournalMutation) : MlsJournaledReceiveResult
    data class ApplicationRefused(val reason: MlsAtomicCommitRefusal) : MlsJournaledReceiveResult
}

/**
 * Receive-journal boundary between a provider mutation and the app-database transaction. This
 * boundary alone does not serialize independent processes or make the provider flush atomic.
 *
 * Required call order for a new receive:
 *
 * 1. [prepareReceive] and wait for [MlsJournalMutation.Applied].
 * 2. Ask the OpenMLS/provider adapter to apply the receive.
 * 3. [providerApplied] with the provider's authenticated post-state digest.
 * 4. Commit the canonical application effects through [MlsAtomicCommitCoordinator]. The native
 * provider state is not rewritten from the fence checkpoint.
 *
 * A failure after journal preparation can leave a row for startup [recover], which compares the
 * provider's authenticated state with both recorded digests. A pre-state observation alone cannot
 * exclude another still-running provider operation, so the journal is retained and recovery blocks.
 * An expected post-state follows the existing app-repair path; other states remain blocked. This
 * does not serialize separate processes or prove the post-state is stable against other writers.
 */
internal class MlsCrashRecoveryCoordinator(
    private val journal: MlsCommitJournalStore,
    private val atomicCommit: MlsAtomicCommitCoordinator,
    private val nowMillis: () -> Long,
) {

    suspend fun prepareReceive(
        request: MlsAtomicCommitRequest,
        preStateDigest: ByteArray,
        postStateDigest: ByteArray,
    ): MlsJournalMutation {
        if (request.invalidReason() != null ||
            preStateDigest.size != STATE_DIGEST_BYTES ||
            postStateDigest.size != STATE_DIGEST_BYTES ||
            preStateDigest.contentEquals(postStateDigest)
        ) {
            return MlsJournalMutation.InvalidInput
        }
        val now = nowMillis()
        val entry = MlsCommitJournalEntry(
            key = MlsCommitJournalKey(
                localDeviceId = request.localDeviceId,
                groupId = request.copyGroupId(),
                canonicalId = request.canonicalMessage.canonicalId,
            ),
            conversationId = request.canonicalMessage.conversationId,
            eventKind = request.canonicalMessage.eventKind,
            epoch = request.canonicalMessage.epoch,
            ciphertext = request.canonicalMessage.copyCiphertext(),
            authenticatedData = request.canonicalMessage.copyAuthenticatedData(),
            contentDigest = request.dedupeMarker.copyDigest(),
            preStateDigest = preStateDigest,
            postStateDigest = postStateDigest,
            phase = MlsCommitJournalPhase.PREPARED,
            createdAtMillis = now,
            updatedAtMillis = now,
        )
        return journal.prepare(entry)
    }

    /**
     * Executes the required prepare → provider → app-transaction order for a new receive. A
     * provider refusal or exception leaves the journal in place; startup recovery decides whether
     * its state is pre- or post-mutation instead of guessing from an exception.
     */
    suspend fun journalAndApply(
        request: MlsAtomicCommitRequest,
        preStateDigest: ByteArray,
        postStateDigest: ByteArray,
        providerApply: suspend () -> MlsProviderApplyResult,
    ): MlsJournaledReceiveResult {
        val key = MlsCommitJournalKey(
            localDeviceId = request.localDeviceId,
            groupId = request.copyGroupId(),
            canonicalId = request.canonicalMessage.canonicalId,
        )
        return when (prepareReceive(request, preStateDigest, postStateDigest)) {
            MlsJournalMutation.Applied -> {
                val providerResult = try {
                    providerApply()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return MlsJournaledReceiveResult.ProviderFailed
                }
                when (providerResult) {
                    MlsProviderApplyResult.Refused -> MlsJournaledReceiveResult.ProviderRefused
                    is MlsProviderApplyResult.Applied -> {
                        when (val marked = providerApplied(key, providerResult.copyPostStateDigest())) {
                            MlsJournalMutation.Applied ->
                                when (val committed = commitProviderAppliedReceive(request, key)) {
                                    is MlsAtomicCommitResult.Refused ->
                                        MlsJournaledReceiveResult.ApplicationRefused(committed.reason)
                                    else -> MlsJournaledReceiveResult.Completed(committed)
                                }
                            else -> MlsJournaledReceiveResult.JournalRefused(marked)
                        }
                    }
                }
            }
            MlsJournalMutation.AlreadyExists -> MlsJournaledReceiveResult.JournalAlreadyExists
            MlsJournalMutation.Conflict ->
                MlsJournaledReceiveResult.JournalRefused(MlsJournalMutation.Conflict)
            MlsJournalMutation.InvalidInput ->
                MlsJournaledReceiveResult.JournalRefused(MlsJournalMutation.InvalidInput)
            MlsJournalMutation.Missing ->
                MlsJournaledReceiveResult.JournalRefused(MlsJournalMutation.Missing)
            MlsJournalMutation.Unavailable ->
                MlsJournaledReceiveResult.JournalRefused(MlsJournalMutation.Unavailable)
        }
    }

    /** Completes the app-side transaction after the external provider reports success. */
    suspend fun commitProviderAppliedReceive(
        request: MlsAtomicCommitRequest,
        key: MlsCommitJournalKey,
    ): MlsAtomicCommitResult = atomicCommit.commitProviderBackedReceive(request, key)

    suspend fun providerApplied(
        key: MlsCommitJournalKey,
        observedPostStateDigest: ByteArray,
    ): MlsJournalMutation =
        if (observedPostStateDigest.size != STATE_DIGEST_BYTES) {
            MlsJournalMutation.InvalidInput
        } else {
            journal.markProviderApplied(key, observedPostStateDigest, nowMillis())
        }

    suspend fun recover(provider: MlsProviderStateReader): MlsRecoveryRun =
        when (val pending = journal.pending()) {
            MlsJournalPending.Unavailable -> MlsRecoveryRun.JournalUnavailable
            is MlsJournalPending.Available ->
                MlsRecoveryRun.Completed(pending.entries.map { entry -> recoverOne(entry, provider) })
        }

    private suspend fun recoverOne(
        entry: MlsCommitJournalEntry,
        provider: MlsProviderStateReader,
    ): MlsRecoveryOutcome {
        val key = entry.key
        if (entry.phase != MlsCommitJournalPhase.PREPARED &&
            entry.phase != MlsCommitJournalPhase.PROVIDER_APPLIED
        ) {
            return MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.InvalidJournalPhase)
        }

        return when (val state = provider.read(key.localDeviceId, key.copyGroupId())) {
            MlsProviderStateRead.Unavailable ->
                MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderUnavailable)
            MlsProviderStateRead.Missing ->
                MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderStateMissing)
            is MlsProviderStateRead.Available -> recoverAvailable(entry, state)
        }
    }

    private suspend fun recoverAvailable(
        entry: MlsCommitJournalEntry,
        state: MlsProviderStateRead.Available,
    ): MlsRecoveryOutcome {
        val key = entry.key
        val digest = state.copyStateDigest()
        return when {
            digest.contentEquals(entry.copyPreStateDigest()) && entry.phase == MlsCommitJournalPhase.PREPARED ->
                // A second instance may have prepared the journal and still be about to apply it.
                // Deleting on this point-in-time read could erase that in-flight operation's fence.
                MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPreStateUnproven)
            digest.contentEquals(entry.copyPreStateDigest()) ->
                MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderRolledBackAfterApply)
            digest.contentEquals(entry.copyPostStateDigest()) -> {
                val request = entry.toRequest(state.checkpoint)
                when (atomicCommit.commitProviderBackedReceive(request, key)) {
                    MlsAtomicCommitResult.Applied,
                    is MlsAtomicCommitResult.Replayed,
                    -> MlsRecoveryOutcome.Recovered(key)
                    is MlsAtomicCommitResult.Refused ->
                        MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.AtomicCommitRefused)
                }
            }
            else -> MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderStateDiverged)
        }
    }

    private fun MlsCommitJournalEntry.toRequest(state: MlsSerializedGroupState): MlsAtomicCommitRequest {
        val groupId = key.copyGroupId()
        // The provider reader returns the authenticated fence checkpoint. It is carried through the
        // request for validation/diagnostics only; commitProviderBackedReceive never writes it as
        // application group state.
        return MlsAtomicCommitRequest(
            localDeviceId = key.localDeviceId,
            groupId = groupId,
            serializedGroupState = state,
            canonicalMessage = MlsCanonicalMessageRecord(
                conversationId = conversationId,
                canonicalId = key.canonicalId,
                eventKind = eventKind,
                epoch = epoch,
                groupId = groupId,
                ciphertext = copyCiphertext(),
                authenticatedData = copyAuthenticatedData(),
            ),
            dedupeMarker = MlsDedupeMarker(
                canonicalId = key.canonicalId,
                groupId = groupId,
                digest = copyContentDigest(),
            ),
        )
    }

    private companion object {
        const val STATE_DIGEST_BYTES: Int = 32
    }
}

/** The provider adapter owns OpenMLS; this port only reads its authenticated current checkpoint. */
internal fun interface MlsProviderStateReader {
    suspend fun read(localDeviceId: String, groupId: ByteArray): MlsProviderStateRead

    /**
     * Proves that the owner-bound protected provider can be queried before an empty journal is
     * interpreted as safe. Unknown readers fail closed rather than inheriting an empty success.
     */
    suspend fun checkAvailability(): MlsProviderStateAvailability =
        MlsProviderStateAvailability.Unavailable
}

internal sealed interface MlsProviderStateAvailability {
    data object Available : MlsProviderStateAvailability
    data object Unavailable : MlsProviderStateAvailability
}
