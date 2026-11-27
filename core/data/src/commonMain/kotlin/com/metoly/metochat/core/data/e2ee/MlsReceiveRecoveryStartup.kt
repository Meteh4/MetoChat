@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Typed status exposed to the app-startup/native bridge boundary. */
internal sealed interface MlsStartupRecoveryState {
    /** No owner/provider has been supplied for this process yet. */
    data object NotStarted : MlsStartupRecoveryState

    /** Recovery is the only operation allowed to inspect pending receive fences at this moment. */
    data object Running : MlsStartupRecoveryState

    /** Every pending row has a resolved recovery outcome; unproven pre-state rows stay blocked. */
    data class Ready(
        val repaired: Int,
        val rolledBack: Int,
    ) : MlsStartupRecoveryState

    /** At least one row remains unresolved; callers must not release its message as committed. */
    data class Blocked(
        val count: Int,
        val reasons: List<MlsRecoveryBlockReason>,
    ) : MlsStartupRecoveryState

    /** The journal could not be read, so no receive is declared safe. */
    data object JournalUnavailable : MlsStartupRecoveryState

    /** The native/provider bridge is not installed or is not ready for this process. */
    data object ProviderUnavailable : MlsStartupRecoveryState

    /** An unexpected non-cancellation failure stopped recovery; the process remains fail-closed. */
    data object Failed : MlsStartupRecoveryState
}

/** Provider-independent port used by startup code and easily replaced by the native adapter. */
internal fun interface MlsReceiveRecoveryPort {
    suspend fun recover(provider: MlsProviderStateReader): MlsRecoveryRun
}

/**
 * Hook for the native OpenMLS adapter. Returning null is deliberately different from an empty
 * journal: the process has no authenticated provider state reader, so pending receives remain
 * fenced and the caller must not release plaintext.
 */
internal fun interface MlsProviderStateReaderFactory {
    suspend fun open(ownerId: String, localDeviceId: String): MlsProviderStateReader?
}

/** Fail-closed factory for targets that do not yet ship a native provider/state-reader bridge. */
internal object UnavailableMlsProviderStateReaderFactory : MlsProviderStateReaderFactory {
    override suspend fun open(ownerId: String, localDeviceId: String): MlsProviderStateReader? = null
}

/**
 * Serializes startup/reconnect recovery attempts and turns the journal result into a fail-closed
 * lifecycle state.
 *
 * The app/native entry point supplies a provider reader only after the authenticated OpenMLS core is
 * initialized and the local owner is active. Calling this more than once is safe: the underlying
 * journal/dedupe boundary is idempotent, while this instance's mutex serializes its own workers.
 * It does not lock other instances or processes, and blocked journals have no automatic release.
 */
internal class MlsReceiveRecoveryStartup(
    private val recovery: MlsReceiveRecoveryPort,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<MlsStartupRecoveryState>(MlsStartupRecoveryState.NotStarted)
    // A lost candidate/journal/provider outcome is not cleared by an empty read or owner reset.
    // This process-local quarantine lasts for this admission instance's lifetime.
    private var unresolvedReceiveAttempt = false

    val state: StateFlow<MlsStartupRecoveryState> = _state.asStateFlow()

    /** Receive processing is fenced until startup recovery has produced an explicit Ready state. */
    fun canAcceptReceives(): Boolean = state.value is MlsStartupRecoveryState.Ready

    suspend fun runAtStartup(provider: MlsProviderStateReader): MlsStartupRecoveryState = mutex.withLock {
        if (unresolvedReceiveAttempt) {
            _state.value = MlsStartupRecoveryState.Failed
            return@withLock MlsStartupRecoveryState.Failed
        }
        _state.value = MlsStartupRecoveryState.Running
        val run = try {
            // A zero-row journal is not proof that the native provider is usable. Probe the
            // owner-bound protected boundary first; only an explicit available result permits the
            // recovery coordinator to interpret an empty journal as Ready.
            if (provider.checkAvailability() != MlsProviderStateAvailability.Available) {
                _state.value = MlsStartupRecoveryState.ProviderUnavailable
                return@withLock MlsStartupRecoveryState.ProviderUnavailable
            }
            recovery.recover(provider)
        } catch (cancelled: CancellationException) {
            _state.value = MlsStartupRecoveryState.NotStarted
            throw cancelled
        } catch (_: Exception) {
            _state.value = MlsStartupRecoveryState.Failed
            return@withLock MlsStartupRecoveryState.Failed
        }
        val next = run.toStartupState()
        _state.value = next
        next
    }

    suspend fun markProviderUnavailable(): MlsStartupRecoveryState = mutex.withLock {
        _state.value = MlsStartupRecoveryState.ProviderUnavailable
        _state.value
    }

    suspend fun markFailed(): MlsStartupRecoveryState = mutex.withLock {
        _state.value = MlsStartupRecoveryState.Failed
        _state.value
    }

    suspend fun reset(): MlsStartupRecoveryState = mutex.withLock {
        _state.value = MlsStartupRecoveryState.NotStarted
        _state.value
    }

    /**
     * Admits one receive only while recovery has completed successfully. The same mutex protects
     * the check and the whole admitted operation, so a restart/owner transition cannot change the
     * namespace between authorization and the state mutation or plaintext release.
     */
    suspend fun <T> withReadyReceive(operation: suspend () -> T): T? = mutex.withLock {
        if (_state.value !is MlsStartupRecoveryState.Ready) return@withLock null
        operation()
    }

    /** Tracks a returned candidate and journal attempt under the same lock as receive admission. */
    suspend fun <T> withReadyJournalReceive(operation: suspend (MlsReceiveJournalAttempt) -> T): T? = mutex.withLock {
        if (_state.value !is MlsStartupRecoveryState.Ready) return@withLock null
        val attempt = MlsReceiveJournalAttempt()
        try {
            operation(attempt)
        } finally {
            if (attempt.unresolved) {
                unresolvedReceiveAttempt = true
                _state.value = MlsStartupRecoveryState.Failed
            }
        }
    }

    private fun MlsRecoveryRun.toStartupState(): MlsStartupRecoveryState = when (this) {
        MlsRecoveryRun.JournalUnavailable -> MlsStartupRecoveryState.JournalUnavailable
        is MlsRecoveryRun.Completed -> {
            val blocked = outcomes.filterIsInstance<MlsRecoveryOutcome.Blocked>()
            if (blocked.isNotEmpty()) {
                MlsStartupRecoveryState.Blocked(
                    count = blocked.size,
                    reasons = blocked.map { it.reason }.distinct(),
                )
            } else {
                MlsStartupRecoveryState.Ready(
                    repaired = outcomes.count { it is MlsRecoveryOutcome.Recovered },
                    rolledBack = outcomes.count { it is MlsRecoveryOutcome.RolledBack },
                )
            }
        }
    }
}

/** A local candidate/journal token, not a durable fence or cross-instance ownership proof. */
internal class MlsReceiveJournalAttempt {
    var unresolved: Boolean = false
        private set

    private var journalAttemptStarted = false

    fun beforeCandidateValidation() { unresolved = true }
    fun afterCandidateDiscard() {
        if (!journalAttemptStarted) unresolved = false
    }
    fun beforeJournalPrepare() {
        journalAttemptStarted = true
        unresolved = true
    }
    fun afterJournalCommit() { unresolved = false }
}

/**
 * Admission contract shared by the native MLS operation and every incoming plaintext opener.
 * Missing admission is not a legacy success path: targets/tests that do not install an explicit
 * implementation receive [MlsReceiveAdmissionUnavailable] and remain fenced.
 */
internal interface MlsReceiveAdmission {
    suspend fun <T> withReadyReceive(operation: suspend () -> T): T?
}

/** Copy-owning candidate returned by the staged native OpenMLS processor.
 *
 * [serializedGroupState] is the authenticated receive-fence checkpoint, not a second native
 * provider snapshot; the provider records stay behind the storage bridge.
 */
internal class MlsNativeReceiveCandidate(
    val operationId: String,
    plaintext: ByteArray,
    authenticatedData: ByteArray,
    val epoch: Long,
    serializedGroupState: ByteArray,
    preStateDigest: ByteArray,
    postStateDigest: ByteArray,
    contentDigest: ByteArray,
) {
    // UniFFI record fields are mutable JVM arrays. A candidate outlives the generated result, so
    // every byte field must detach before the adapter clears the FFI-owned buffers.
    val plaintext: ByteArray = plaintext.copyOf()
    val authenticatedData: ByteArray = authenticatedData.copyOf()
    val serializedGroupState: ByteArray = serializedGroupState.copyOf()
    val preStateDigest: ByteArray = preStateDigest.copyOf()
    val postStateDigest: ByteArray = postStateDigest.copyOf()
    val contentDigest: ByteArray = contentDigest.copyOf()

    fun clear() {
        plaintext.fill(0)
        authenticatedData.fill(0)
        serializedGroupState.fill(0)
        preStateDigest.fill(0)
        postStateDigest.fill(0)
        contentDigest.fill(0)
    }
}

/** Platform adapter for the two-phase native OpenMLS receive operation. */
internal interface MlsNativeReceiveAdapter : MlsPastEpochSecretCleanup, MlsGroupStateDeletionAdapter {
    suspend fun prepare(
        localDeviceId: String,
        groupId: ByteArray,
        serializedMessage: ByteArray,
    ): MlsNativeReceiveCandidate?

    suspend fun commit(operationId: String): Boolean

    suspend fun discard(operationId: String): Boolean

    override suspend fun deletePastEpochSecrets(localDeviceId: String, groupId: ByteArray): Boolean = false

    override suspend fun deleteGroupState(localDeviceId: String, groupId: ByteArray): Boolean = false
}

/** Targets without a native processor remain unable to prepare a receive. */
internal object UnavailableMlsNativeReceiveAdapter : MlsNativeReceiveAdapter {
    override suspend fun prepare(
        localDeviceId: String,
        groupId: ByteArray,
        serializedMessage: ByteArray,
    ): MlsNativeReceiveCandidate? = null

    override suspend fun commit(operationId: String): Boolean = false

    override suspend fun discard(operationId: String): Boolean = false
}

/** Fail-closed default used by manual/test constructions that do not install startup recovery. */
internal object MlsReceiveAdmissionUnavailable : MlsReceiveAdmission {
    override suspend fun <T> withReadyReceive(operation: suspend () -> T): T? = null
}

/**
 * Production caller boundary for one serialized OpenMLS application message.
 *
 * The concrete receive path owns the startup mutex, journal ordering, native prepare/commit pair,
 * and plaintext release gate. Keeping this interface separate lets the deployed message/preview
 * openers use the same path without learning about the native adapter or journal stores.
 */
internal interface MlsNativeApplicationReceiver {
    suspend fun <T> processNativeApplication(
        localDeviceId: String,
        groupId: ByteArray,
        conversationId: String,
        canonicalId: String,
        eventKind: String,
        serializedMessage: ByteArray,
        /** Epoch projected by the authenticated transport envelope, when the caller has one. */
        expectedEpoch: Long? = null,
        /** AAD projected by the authenticated transport envelope, when the caller has one. */
        expectedAuthenticatedData: ByteArray? = null,
        release: suspend (ByteArray) -> T,
    ): MlsIncomingReceiveResult<T>
}

/**
 * The receive-path adapter shared by the native MLS operation and the existing message opener.
 *
 * The native adapter calls [commitAcceptedReceiveAndRelease] after it has processed one ciphertext
 * and produced the candidate post-state. The message repository uses [withReadyReceive] for its
 * currently deployed group-ciphertext opener, so no incoming encrypted content is released while
 * startup recovery is running, unavailable, blocked, or failed.
 */
internal class MlsIncomingReceivePath(
    private val startup: MlsReceiveRecoveryStartup,
    private val atomicCommit: MlsAtomicCommitCoordinator,
    private val crashRecovery: MlsCrashRecoveryCoordinator? = null,
    private val nativeAdapter: MlsNativeReceiveAdapter = UnavailableMlsNativeReceiveAdapter,
    private val maintenance: MlsPastEpochSecretMaintenance = UnavailableMlsPastEpochSecretMaintenance,
) : MlsReceiveAdmission, MlsNativeApplicationReceiver {

    /** Runs the durable commit gate and releases plaintext only after it reports success. */
    suspend fun <T> commitAcceptedReceiveAndRelease(
        request: MlsAtomicCommitRequest,
        plaintext: ByteArray,
        release: suspend (ByteArray) -> T,
    ): MlsIncomingReceiveResult<T> =
        startup.withReadyReceive {
            atomicCommit.commitAcceptedReceiveAndRelease(request, plaintext, release)
        } ?: run {
            plaintext.fill(0)
            MlsIncomingReceiveResult.RecoveryNotReady
        }

    /**
     * Runs the staged native receive in the only safe order: prepare in native memory, persist the
     * durable journal, flush native provider writes, mark the post-state, repair the application
     * transaction, and release plaintext last. The startup mutex remains held for the whole chain.
     */
    override suspend fun <T> processNativeApplication(
        localDeviceId: String,
        groupId: ByteArray,
        conversationId: String,
        canonicalId: String,
        eventKind: String,
        serializedMessage: ByteArray,
        expectedEpoch: Long?,
        expectedAuthenticatedData: ByteArray?,
        release: suspend (ByteArray) -> T,
    ): MlsIncomingReceiveResult<T> = startup.withReadyJournalReceive { attempt ->
        if (!maintenance.registerGroup(groupId)) {
            return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.GroupState,
                    MlsAtomicCommitWriteRefusal.Unavailable,
                ),
            )
        }
        val recovery = crashRecovery
            ?: return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Journal,
                    MlsAtomicCommitWriteRefusal.Unavailable,
                ),
            )
        var candidate: MlsNativeReceiveCandidate? = null
        var request: MlsAtomicCommitRequest? = null
        var journalPrepared = false
        try {
            val nativeGroupId = groupId.copyOf()
            val nativeSerializedMessage = serializedMessage.copyOf()
            val preparedCandidate = try {
                nativeAdapter.prepare(localDeviceId, nativeGroupId, nativeSerializedMessage)
            } finally {
                nativeGroupId.fill(0)
                nativeSerializedMessage.fill(0)
            } ?: return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.GroupState,
                    MlsAtomicCommitWriteRefusal.Unavailable,
                ),
            )
            candidate = preparedCandidate
            // A returned native candidate owns a process-local reservation until commit/discard.
            // Keep admission closed if validation or cleanup leaves that outcome uncertain.
            attempt.beforeCandidateValidation()
            val epochMatches = expectedEpoch == null || preparedCandidate.epoch == expectedEpoch
            if (!epochMatches) {
                preparedCandidate.plaintext.fill(0)
                if (nativeAdapter.discard(preparedCandidate.operationId)) attempt.afterCandidateDiscard()
                return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                    MlsAtomicCommitRefusal.Write(
                        MlsAtomicCommitPart.CanonicalMessage,
                        MlsAtomicCommitWriteRefusal.ConstraintViolation,
                    ),
                )
            }
            val expectedAad = expectedAuthenticatedData?.copyOf()
            val authenticatedDataMatches = try {
                expectedAad == null ||
                    preparedCandidate.authenticatedData.contentEquals(expectedAad)
            } finally {
                expectedAad?.fill(0)
            }
            if (!authenticatedDataMatches) {
                preparedCandidate.plaintext.fill(0)
                if (nativeAdapter.discard(preparedCandidate.operationId)) attempt.afterCandidateDiscard()
                return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                    MlsAtomicCommitRefusal.Write(
                        MlsAtomicCommitPart.CanonicalMessage,
                        MlsAtomicCommitWriteRefusal.ConstraintViolation,
                    ),
                )
            }
            val receiveRequest = MlsAtomicCommitRequest(
                localDeviceId = localDeviceId,
                groupId = groupId.copyOf(),
                serializedGroupState = MlsSerializedGroupState(preparedCandidate.serializedGroupState),
                canonicalMessage = MlsCanonicalMessageRecord(
                    conversationId = conversationId,
                    canonicalId = canonicalId,
                    eventKind = eventKind,
                    epoch = preparedCandidate.epoch,
                    groupId = groupId.copyOf(),
                    ciphertext = serializedMessage.copyOf(),
                    authenticatedData = preparedCandidate.authenticatedData.copyOf(),
                ),
                dedupeMarker = MlsDedupeMarker(
                    canonicalId = canonicalId,
                    groupId = groupId.copyOf(),
                    digest = preparedCandidate.contentDigest.copyOf(),
                ),
            )
            request = receiveRequest
            // A failed or cancelled prepare may still have persisted the journal. Quarantine this
            // admission instance unless the later app transaction is positively acknowledged.
            attempt.beforeJournalPrepare()
            when (recovery.prepareReceive(receiveRequest, preparedCandidate.preStateDigest, preparedCandidate.postStateDigest)) {
                MlsJournalMutation.Applied -> journalPrepared = true
                else -> {
                    preparedCandidate.plaintext.fill(0)
                    nativeAdapter.discard(preparedCandidate.operationId)
                    return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                        MlsAtomicCommitRefusal.Write(
                            MlsAtomicCommitPart.Journal,
                            MlsAtomicCommitWriteRefusal.Unavailable,
                        ),
                    )
                }
            }
            if (!nativeAdapter.commit(preparedCandidate.operationId)) {
                preparedCandidate.plaintext.fill(0)
                return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                    MlsAtomicCommitRefusal.Write(
                        MlsAtomicCommitPart.GroupState,
                        MlsAtomicCommitWriteRefusal.Unavailable,
                    ),
                )
            }
            val key = MlsCommitJournalKey(
                localDeviceId = localDeviceId,
                groupId = groupId.copyOf(),
                canonicalId = canonicalId,
            )
            if (recovery.providerApplied(key, preparedCandidate.postStateDigest) != MlsJournalMutation.Applied) {
                preparedCandidate.plaintext.fill(0)
                return@withReadyJournalReceive MlsIncomingReceiveResult.Refused(
                    MlsAtomicCommitRefusal.Write(
                        MlsAtomicCommitPart.Journal,
                        MlsAtomicCommitWriteRefusal.Unavailable,
                    ),
                )
            }
            when (val committed = recovery.commitProviderAppliedReceive(receiveRequest, key)) {
                MlsAtomicCommitResult.Applied -> {
                    attempt.afterJournalCommit()
                    // Catch-up/page refresh has now committed the provider and app rows. Run the
                    // bounded native maintenance pass before releasing plaintext; a refusal keeps
                    // OpenMLS's MaxEpochs ceiling in force and never falls back to row deletion.
                    val maintenanceGroupId = groupId.copyOf()
                    try {
                        maintenance.afterCatchUp(localDeviceId, maintenanceGroupId)
                    } finally {
                        maintenanceGroupId.fill(0)
                    }
                    try {
                        MlsIncomingReceiveResult.Released(release(preparedCandidate.plaintext))
                    } finally {
                        preparedCandidate.plaintext.fill(0)
                    }
                }
                is MlsAtomicCommitResult.Replayed -> {
                    attempt.afterJournalCommit()
                    preparedCandidate.plaintext.fill(0)
                    MlsIncomingReceiveResult.Replayed(committed.canonicalMessage)
                }
                is MlsAtomicCommitResult.Refused -> {
                    preparedCandidate.plaintext.fill(0)
                    MlsIncomingReceiveResult.Refused(committed.reason)
                }
            }
        } catch (cancelled: CancellationException) {
            if (!journalPrepared && discardPreparedCandidate(candidate)) {
                attempt.afterCandidateDiscard()
            }
            candidate?.plaintext?.fill(0)
            throw cancelled
        } catch (_: Exception) {
            if (!journalPrepared && discardPreparedCandidate(candidate)) {
                attempt.afterCandidateDiscard()
            }
            candidate?.plaintext?.fill(0)
            MlsIncomingReceiveResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Journal,
                    MlsAtomicCommitWriteRefusal.Unavailable,
                ),
            )
        } finally {
            request?.clear()
            candidate?.clear()
        }
    } ?: MlsIncomingReceiveResult.RecoveryNotReady

    private suspend fun discardPreparedCandidate(candidate: MlsNativeReceiveCandidate?): Boolean {
        candidate ?: return false
        return try {
            nativeAdapter.discard(candidate.operationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A lost or refused cleanup is not evidence that the reservation was released.
            false
        }
    }

    /** Fences the deployed incoming opener until native restart recovery is explicitly Ready. */
    override suspend fun <T> withReadyReceive(operation: suspend () -> T): T? =
        startup.withReadyReceive(operation)
}

/**
 * Process-start orchestration. It waits for the owner boundary before asking a native bridge for a
 * provider reader, then runs recovery before that owner can use the receive path. Owner changes
 * cancel the previous attempt, so a reader opened for another account cannot finish against this
 * account's journal.
 *
 * Targets without a generated native bridge intentionally bind the unavailable factory. That leaves
 * their startup state fenced rather than pretending an empty journal or a legacy cipher is safe;
 * Android binds the owner-scoped UniFFI reader in its platform module.
 */
internal class MlsReceiveRecoverySupervisor(
    owner: LocalDataOwner,
    identity: DeviceIdentity,
    providerFactory: MlsProviderStateReaderFactory,
    private val startup: MlsReceiveRecoveryStartup,
    applicationScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
) {
    internal val job: Job = applicationScope.launch {
        owner.userId
            .collectLatest { ownerId ->
                if (ownerId == null) {
                    startup.reset()
                    return@collectLatest
                }
                // Reset before opening the new owner's reader. Without this transition, a Ready
                // state from owner A could authorize one receive while owner B's provider is still
                // being constructed.
                startup.reset()
                try {
                    val localDeviceId = withContext(ioDispatcher) { identity.deviceInfo().deviceId }
                    val provider = providerFactory.open(ownerId, localDeviceId)
                    if (provider == null) {
                        startup.markProviderUnavailable()
                    } else {
                        startup.runAtStartup(provider)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    startup.markFailed()
                }
            }
    }
}
