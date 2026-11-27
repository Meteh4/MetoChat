@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.metochat_mls_core.MlsNativeOutgoingException
import uniffi.metochat_mls_core.MlsNativeOutgoingResult

private fun String.diagId(): String = if (length <= 12) this else take(12)

/**
 * Android owner-bound adapter for the staged UniFFI OpenMLS outbound processor.
 *
 * It mirrors the receive adapter's lifecycle: one callback/processor is bound to one authenticated
 * owner generation and installation, every byte field is copied before the generated result is cleared, and a
 * candidate is discarded only when the Kotlin atomic commit gate refuses it. Native provider writes
 * are never replaced with an in-memory, file, or legacy-ciphertext fallback.
 */
internal class AndroidMlsNativeOutgoingAdapter(
    private val factory: AndroidMlsProviderStateReaderFactory,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher,
) : MlsNativeOutgoingAdapter {

    override val enabled: Boolean = true

    private val log = Logger.withTag("MlsOutgoingAndroid")
    private var processor: BoundProcessor? = null
    private val preparedOperations = mutableMapOf<String, BoundProcessor>()
    private val lifecycleOperations = mutableMapOf<String, BoundProcessor>()
    private val operationMutex = Mutex()

    override suspend fun prepare(
        accountId: String,
        conversationId: String,
        localDeviceId: String,
        clientMessageId: String,
        groupId: ByteArray,
        plaintext: ByteArray,
    ): MlsNativeOutgoingCandidate? = withContext(ioDispatcher) {
        operationMutex.withLock {
            log.i {
                "[MLS-DIAG] prepare start account=${accountId.diagId()} conversation=${conversationId.diagId()} " +
                    "client=${clientMessageId.diagId()} device=${localDeviceId.diagId()} " +
                    "groupBytes=${groupId.size} plaintextBytes=${plaintext.size}"
            }
            val ownerId = owner.userId.value ?: run {
                log.e { "[MLS-DIAG] prepare refused code=${MlsFailureCode.OwnerUnavailable.value}" }
                return@withLock null
            }
            if (ownerId != accountId || localDeviceId.isBlank()) {
                log.e {
                    "[MLS-DIAG] prepare refused " +
                        "code=${MlsFailureCode.InvalidInput.value} owner=${ownerId.diagId()} " +
                        "account=${accountId.diagId()} deviceBlank=${localDeviceId.isBlank()}"
                }
                return@withLock null
            }
            val bound = processorFor(ownerId, localDeviceId) ?: run {
                log.e {
                    "[MLS-DIAG] prepare refused " +
                        "code=${MlsFailureCode.ProviderUnavailable.value} owner=${ownerId.diagId()} " +
                        "device=${localDeviceId.diagId()}"
                }
                return@withLock null
            }
            if (!isCurrentBinding(bound)) {
                log.e { "[MLS-DIAG] prepare refused code=${MlsFailureCode.StaleBinding.value}" }
                return@withLock null
            }

            var nativeResult: MlsNativeOutgoingResult? = null
            val nativeGroupId = groupId.copyOf()
            val nativePlaintext = plaintext.copyOf()
            try {
                val result = bound.processor.prepareApplicationMessage(
                    accountId,
                    conversationId,
                    localDeviceId,
                    clientMessageId,
                    nativeGroupId,
                    nativePlaintext,
                ).also { nativeResult = it }
                // UniFFI record fields are mutable JVM arrays. Detach explicitly at the FFI
                // boundary, before the generated result is wiped in finally; the candidate also
                // owns its own defensive copies for callers outside this adapter.
                val candidate = MlsNativeOutgoingCandidate(
                    operationId = result.operationId,
                    serializedMessage = result.serializedMessage.copyOf(),
                    authenticatedData = result.authenticatedData.copyOf(),
                    epoch = result.epoch,
                    serializedGroupState = result.serializedGroupState.copyOf(),
                    preStateDigest = result.preStateDigest.copyOf(),
                    postStateDigest = result.postStateDigest.copyOf(),
                    contentDigest = result.contentDigest.copyOf(),
                )
                preparedOperations[candidate.operationId] = bound
                log.i {
                    "[MLS-DIAG] native prepare succeeded operation=${candidate.operationId.diagId()} " +
                        "epoch=${candidate.epoch} messageBytes=${candidate.serializedMessage.size} " +
                        "aadBytes=${candidate.authenticatedData.size} stateBytes=${candidate.serializedGroupState.size}"
                }
                candidate
            } catch (cancelled: CancellationException) {
                log.w {
                    "[MLS-DIAG] native prepare cancelled code=${cancelled.androidMlsFailureCode().value}"
                }
                nativeResult?.let { result ->
                    try {
                        bound.processor.discardApplicationMessage(result.operationId)
                    } catch (_: Throwable) {
                        // Preserve cancellation; the durable pre-fence remains the recovery source
                        // of truth if the best-effort native discard cannot run.
                    }
                }
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native prepare failed code=${error.androidMlsFailureCode().value} " +
                        "account=${accountId.diagId()} conversation=${conversationId.diagId()} " +
                        "client=${clientMessageId.diagId()}"
                }
                nativeResult?.let { result ->
                    try {
                        bound.processor.discardApplicationMessage(result.operationId)
                    } catch (discardError: Throwable) {
                        log.w {
                            "[MLS-DIAG] discard after failed native prepare also failed " +
                                "code=${discardError.androidMlsFailureCode().value} " +
                                "operation=${result.operationId.diagId()}"
                        }
                    }
                }
                null
            } finally {
                nativeResult?.let { result ->
                    result.serializedMessage.fill(0)
                    result.authenticatedData.fill(0)
                    result.serializedGroupState.fill(0)
                    result.preStateDigest.fill(0)
                    result.postStateDigest.fill(0)
                    result.contentDigest.fill(0)
                }
                nativePlaintext.fill(0)
                nativeGroupId.fill(0)
                plaintext.fill(0)
                groupId.fill(0)
            }
        }
    }

    override suspend fun provisionDevice(
        accountId: String,
        deviceId: String,
        keyVersion: Long,
        challenge: String,
    ): MlsNativeDeviceProvisioning? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            if (ownerId != accountId || deviceId.isBlank()) return@withLock null
            val bound = processorFor(ownerId, deviceId) ?: return@withLock null
            if (!isCurrentBinding(bound)) return@withLock null
            var nativeBytes: ByteArray? = null
            try {
                val result = bound.processor
                    .provisionDevice(accountId, deviceId, keyVersion, challenge)
                    .also { nativeBytes = it }
                MlsNativeLifecycleCodec.parseProvisioning(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] device credential provisioning failed " +
                        "code=${error.androidMlsFailureCode().value}"
                }
                null
            } finally {
                nativeBytes?.fill(0)
            }
        }
    }

    override suspend fun ensureGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        memberKeyPackages: List<ByteArray>,
    ): MlsNativeGroupLifecycle? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            if (ownerId != accountId || deviceId.isBlank()) return@withLock null
            val bound = processorFor(ownerId, deviceId) ?: return@withLock null
            if (!isCurrentBinding(bound)) return@withLock null
            val nativeGroupId = groupId.copyOf()
            val encodedPackages = try {
                MlsNativeLifecycleCodec.encodeKeyPackages(memberKeyPackages)
            } catch (_: IllegalArgumentException) {
                nativeGroupId.fill(0)
                return@withLock null
            }
            var nativeResult: ByteArray? = null
            try {
                val result = bound.processor
                    .ensureGroup(accountId, deviceId, nativeGroupId, encodedPackages)
                    .also { nativeResult = it }
                val parsed = MlsNativeLifecycleCodec.parseGroupLifecycle(result)
                if (parsed != null && parsed.operationId.isNotBlank()) {
                    lifecycleOperations[parsed.operationId] = bound
                }
                parsed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native group lifecycle failed code=${error.androidMlsFailureCode().value}"
                }
                null
            } finally {
                nativeResult?.fill(0)
                encodedPackages.fill(0)
                nativeGroupId.fill(0)
                memberKeyPackages.forEach { it.fill(0) }
            }
        }
    }

    override suspend fun readdForkGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        memberKeyPackages: List<ByteArray>,
    ): MlsNativeGroupLifecycle? = stageForkGroup(
        accountId = accountId,
        deviceId = deviceId,
        groupIds = listOf(groupId),
        memberKeyPackages = memberKeyPackages,
    ) { bound, nativeGroupIds, encodedPackages ->
        bound.processor.readdForkGroup(accountId, deviceId, nativeGroupIds[0], encodedPackages)
    }

    override suspend fun rebootForkGroup(
        accountId: String,
        deviceId: String,
        oldGroupId: ByteArray,
        newGroupId: ByteArray,
        memberKeyPackages: List<ByteArray>,
    ): MlsNativeGroupLifecycle? = stageForkGroup(
        accountId = accountId,
        deviceId = deviceId,
        groupIds = listOf(oldGroupId, newGroupId),
        memberKeyPackages = memberKeyPackages,
    ) { bound, nativeGroupIds, encodedPackages ->
        bound.processor.rebootForkGroup(accountId, deviceId, nativeGroupIds[0], nativeGroupIds[1], encodedPackages)
    }

    /**
     * One owner-bound staging frame shared by both ADR 0078 §2 fork helpers: the caller's group ids
     * and KeyPackages are copied in, the native result is parsed and its operation registered for
     * the shared receipt/commit flow, and every byte field is zeroed on the way out — the same
     * lifecycle [ensureGroup] follows, because a staged fork commit carries the same provider writes.
     */
    private suspend fun stageForkGroup(
        accountId: String,
        deviceId: String,
        groupIds: List<ByteArray>,
        memberKeyPackages: List<ByteArray>,
        stage: suspend (BoundProcessor, List<ByteArray>, ByteArray) -> ByteArray?,
    ): MlsNativeGroupLifecycle? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            if (ownerId != accountId || deviceId.isBlank()) return@withLock null
            val bound = processorFor(ownerId, deviceId) ?: return@withLock null
            if (!isCurrentBinding(bound)) return@withLock null
            val nativeGroupIds = groupIds.map { it.copyOf() }
            val encodedPackages = try {
                MlsNativeLifecycleCodec.encodeKeyPackages(memberKeyPackages)
            } catch (_: IllegalArgumentException) {
                nativeGroupIds.forEach { it.fill(0) }
                return@withLock null
            }
            var nativeResult: ByteArray? = null
            try {
                val result = stage(bound, nativeGroupIds, encodedPackages) ?: return@withLock null
                nativeResult = result
                val parsed = MlsNativeLifecycleCodec.parseGroupLifecycle(result)
                if (parsed != null && parsed.operationId.isNotBlank()) {
                    lifecycleOperations[parsed.operationId] = bound
                }
                parsed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native fork staging failed code=${error.androidMlsFailureCode().value}"
                }
                null
            } finally {
                nativeResult?.fill(0)
                encodedPackages.fill(0)
                nativeGroupIds.forEach { it.fill(0) }
                memberKeyPackages.forEach { it.fill(0) }
            }
        }
    }

    override suspend fun selfUpdateGroup(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): MlsNativeGroupLifecycle? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            if (ownerId != accountId || deviceId.isBlank()) return@withLock null
            val bound = processorFor(ownerId, deviceId) ?: return@withLock null
            if (!isCurrentBinding(bound)) return@withLock null
            val nativeGroupId = groupId.copyOf()
            var nativeResult: ByteArray? = null
            try {
                val result = bound.processor
                    .selfUpdateGroup(accountId, deviceId, nativeGroupId)
                    .also { nativeResult = it }
                val parsed = MlsNativeLifecycleCodec.parseGroupLifecycle(result)
                    ?.takeIf { it.kind == MlsNativeGroupLifecycle.Kind.SelfUpdated }
                if (parsed != null && parsed.operationId.isNotBlank()) {
                    lifecycleOperations[parsed.operationId] = bound
                }
                parsed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native self-update preparation failed code=${error.androidMlsFailureCode().value}"
                }
                null
            } finally {
                nativeResult?.fill(0)
                nativeGroupId.fill(0)
            }
        }
    }

    override suspend fun selfUpdateCount(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): Long? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            if (ownerId != accountId || deviceId.isBlank()) return@withLock null
            val bound = processorFor(ownerId, deviceId) ?: return@withLock null
            if (!isCurrentBinding(bound)) return@withLock null
            val nativeGroupId = groupId.copyOf()
            try {
                bound.processor.selfUpdateCount(accountId, deviceId, nativeGroupId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native self-update cadence read failed code=${error.androidMlsFailureCode().value}"
                }
                null
            } finally {
                nativeGroupId.fill(0)
            }
        }
    }

    override suspend fun commitGroup(
        operationId: String,
        acceptedEpoch: Long,
        acceptedCommitHash: ByteArray,
    ): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            val bound = lifecycleOperations[operationId] ?: return@withLock false
            if (!isCurrentBinding(bound) || acceptedCommitHash.size != 32) return@withLock false
            val nativeHash = acceptedCommitHash.copyOf()
            try {
                bound.processor.commitGroup(operationId, acceptedEpoch, nativeHash)
                lifecycleOperations.remove(operationId)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native group commit failed code=${error.androidMlsFailureCode().value}"
                }
                false
            } finally {
                nativeHash.fill(0)
                acceptedCommitHash.fill(0)
            }
        }
    }

    override suspend fun discardGroup(operationId: String): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            val bound = lifecycleOperations[operationId] ?: return@withLock false
            if (!isCurrentBinding(bound)) return@withLock false
            try {
                bound.processor.discardGroup(operationId)
                lifecycleOperations.remove(operationId)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native group discard failed code=${error.androidMlsFailureCode().value}"
                }
                false
            }
        }
    }

    override suspend fun currentGroupEpoch(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): MlsNativeGroupEpoch = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock MlsNativeGroupEpoch.Unavailable
            if (ownerId != accountId || deviceId.isBlank()) return@withLock MlsNativeGroupEpoch.Unavailable
            val bound = processorFor(ownerId, deviceId)
                ?: return@withLock MlsNativeGroupEpoch.Unavailable
            if (!isCurrentBinding(bound)) return@withLock MlsNativeGroupEpoch.Unavailable
            val nativeGroupId = groupId.copyOf()
            try {
                MlsNativeGroupEpoch.Present(bound.processor.groupEpoch(accountId, deviceId, nativeGroupId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MlsNativeOutgoingException.GroupStateMissing) {
                MlsNativeGroupEpoch.Missing
            } catch (error: Throwable) {
                log.w {
                    "[MLS-DIAG] native group epoch lookup failed " +
                        "code=${error.androidMlsFailureCode().value}"
                }
                MlsNativeGroupEpoch.Unavailable
            } finally {
                nativeGroupId.fill(0)
                groupId.fill(0)
            }
        }
    }

    override suspend fun currentEpochAuthenticatorFingerprint(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): ByteArray? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            if (ownerId != accountId || deviceId.isBlank()) return@withLock null
            val bound = processorFor(ownerId, deviceId)
                ?: return@withLock null
            if (!isCurrentBinding(bound)) return@withLock null
            val nativeGroupId = groupId.copyOf()
            var nativeFingerprint: ByteArray? = null
            try {
                val fingerprint = bound.processor
                    .groupEpochAuthenticatorFingerprint(accountId, deviceId, nativeGroupId)
                    .also { nativeFingerprint = it }
                fingerprint.takeIf { it.size == 32 }?.copyOf()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.w {
                    "[MLS-DIAG] epoch authenticator fingerprint unavailable " +
                        "code=${error.androidMlsFailureCode().value}"
                }
                null
            } finally {
                nativeFingerprint?.fill(0)
                nativeGroupId.fill(0)
                groupId.fill(0)
            }
        }
    }

    override suspend fun signGroupStateEcho(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        acceptedEpoch: Long,
        commitSequence: Long,
        acceptedCommitHash: ByteArray,
    ): ByteArray? = withContext(ioDispatcher) {
        try {
            operationMutex.withLock {
                val ownerId = owner.userId.value ?: return@withLock null
                if (
                    ownerId != accountId || deviceId.isBlank() || acceptedEpoch < 1 ||
                    commitSequence < 1 || acceptedCommitHash.size != 32
                ) return@withLock null
                val bound = processorFor(ownerId, deviceId) ?: return@withLock null
                if (!isCurrentBinding(bound)) return@withLock null
                val nativeGroupId = groupId.copyOf()
                val nativeHash = acceptedCommitHash.copyOf()
                var nativeEcho: ByteArray? = null
                try {
                    bound.processor.signGroupStateEcho(
                        accountId,
                        deviceId,
                        nativeGroupId,
                        acceptedEpoch,
                        commitSequence,
                        nativeHash,
                    ).also { nativeEcho = it }.copyOf()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    log.w { "[MLS-DIAG] state echo signing refused code=${error.androidMlsFailureCode().value}" }
                    null
                } finally {
                    nativeEcho?.fill(0)
                    nativeGroupId.fill(0)
                    nativeHash.fill(0)
                }
            }
        } finally {
            groupId.fill(0)
            acceptedCommitHash.fill(0)
        }
    }

    override suspend fun verifyGroupStateEcho(
        groupId: ByteArray,
        accountId: String,
        deviceId: String,
        epoch: Long,
        commitSequence: Long,
        commitHash: ByteArray,
        epochAuthenticatorFingerprint: ByteArray,
        trustedSigningKeyFingerprint: String,
        serializedEcho: ByteArray,
    ): Boolean = withContext(ioDispatcher) {
        try {
            operationMutex.withLock {
                val ownerId = owner.userId.value ?: return@withLock false
                if (
                    accountId.isBlank() || deviceId.isBlank() || epoch < 1 || commitSequence < 1 ||
                    commitHash.size != 32 || epochAuthenticatorFingerprint.size != 32 ||
                    !trustedSigningKeyFingerprint.startsWith("SHA256:") ||
                    serializedEcho.isEmpty() || serializedEcho.size > 4096
                ) return@withLock false
                val localDeviceId = runCatching { identity.deviceInfo().deviceId }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: return@withLock false
                val bound = processorFor(ownerId, localDeviceId) ?: return@withLock false
                if (!isCurrentBinding(bound)) return@withLock false
                val nativeGroupId = groupId.copyOf()
                val nativeHash = commitHash.copyOf()
                val nativeFingerprint = epochAuthenticatorFingerprint.copyOf()
                val nativeEcho = serializedEcho.copyOf()
                try {
                    bound.processor.verifyGroupStateEcho(
                        nativeGroupId,
                        accountId,
                        deviceId,
                        epoch,
                        commitSequence,
                        nativeHash,
                        nativeFingerprint,
                        trustedSigningKeyFingerprint,
                        nativeEcho,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    log.w { "[MLS-DIAG] state echo verification refused code=${error.androidMlsFailureCode().value}" }
                    false
                } finally {
                    nativeGroupId.fill(0)
                    nativeHash.fill(0)
                    nativeFingerprint.fill(0)
                    nativeEcho.fill(0)
                }
            }
        } finally {
            groupId.fill(0)
            commitHash.fill(0)
            epochAuthenticatorFingerprint.fill(0)
            serializedEcho.fill(0)
        }
    }

    override suspend fun processExistingGroupCommit(
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
        acceptedEpoch: Long,
        acceptedCommit: ByteArray,
        acceptedCommitHash: ByteArray,
        expectedSenderAccountId: String,
        expectedSenderDeviceId: String,
    ): MlsNativeGroupCommitOutcome = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock MlsNativeGroupCommitOutcome.Unavailable
            if (ownerId != accountId || deviceId.isBlank() || acceptedCommitHash.size != 32) return@withLock MlsNativeGroupCommitOutcome.Unavailable
            val bound = processorFor(ownerId, deviceId) ?: return@withLock MlsNativeGroupCommitOutcome.Unavailable
            if (!isCurrentBinding(bound)) return@withLock MlsNativeGroupCommitOutcome.Unavailable
            val nativeGroupId = groupId.copyOf()
            val nativeCommit = acceptedCommit.copyOf()
            val nativeHash = acceptedCommitHash.copyOf()
            var nativeResult: ByteArray? = null
            try {
                val result = bound.processor
                    .processExistingGroupCommit(
                        accountId,
                        deviceId,
                        nativeGroupId,
                        acceptedEpoch,
                        nativeCommit,
                        nativeHash,
                        expectedSenderAccountId,
                        expectedSenderDeviceId,
                    )
                    .also { nativeResult = it }
                MlsNativeLifecycleCodec.parseGroupLifecycle(result)?.let(MlsNativeGroupCommitOutcome::Applied)
                    ?: MlsNativeGroupCommitOutcome.Unavailable
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MlsNativeOutgoingException.MessageInvalid) {
                MlsNativeGroupCommitOutcome.Rejected
            } catch (_: MlsNativeOutgoingException.WrongGroup) {
                MlsNativeGroupCommitOutcome.Rejected
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native existing-group commit unavailable " +
                        "code=${error.androidMlsFailureCode().value}"
                }
                MlsNativeGroupCommitOutcome.Unavailable
            } finally {
                nativeResult?.fill(0)
                nativeHash.fill(0)
                nativeCommit.fill(0)
                nativeGroupId.fill(0)
                acceptedCommitHash.fill(0)
                acceptedCommit.fill(0)
                groupId.fill(0)
            }
        }
    }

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
    ): MlsNativeGroupCommitOutcome = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock MlsNativeGroupCommitOutcome.Unavailable
            if (ownerId != accountId || deviceId.isBlank() || acceptedCommitHash.size != 32) return@withLock MlsNativeGroupCommitOutcome.Unavailable
            val bound = processorFor(ownerId, deviceId) ?: return@withLock MlsNativeGroupCommitOutcome.Unavailable
            if (!isCurrentBinding(bound)) return@withLock MlsNativeGroupCommitOutcome.Unavailable
            val nativeGroupId = groupId.copyOf()
            val nativeWelcome = welcome.copyOf()
            val nativeTree = ratchetTree.copyOf()
            val nativeCommit = acceptedCommit.copyOf()
            val nativeHash = acceptedCommitHash.copyOf()
            var nativeResult: ByteArray? = null
            try {
                val result = bound.processor
                    .joinGroup(
                        accountId,
                        deviceId,
                        nativeGroupId,
                        nativeWelcome,
                        nativeTree,
                        acceptedEpoch,
                        nativeCommit,
                        nativeHash,
                        expectedSenderAccountId,
                        expectedSenderDeviceId,
                    )
                    .also { nativeResult = it }
                MlsNativeLifecycleCodec.parseGroupLifecycle(result)?.let(MlsNativeGroupCommitOutcome::Applied)
                    ?: MlsNativeGroupCommitOutcome.Unavailable
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MlsNativeOutgoingException.MessageInvalid) {
                MlsNativeGroupCommitOutcome.Rejected
            } catch (_: MlsNativeOutgoingException.WrongGroup) {
                MlsNativeGroupCommitOutcome.Rejected
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native Welcome join unavailable code=${error.androidMlsFailureCode().value}"
                }
                MlsNativeGroupCommitOutcome.Unavailable
            } finally {
                nativeResult?.fill(0)
                nativeHash.fill(0)
                nativeCommit.fill(0)
                nativeTree.fill(0)
                nativeWelcome.fill(0)
                nativeGroupId.fill(0)
                acceptedCommitHash.fill(0)
                acceptedCommit.fill(0)
                ratchetTree.fill(0)
                welcome.fill(0)
                groupId.fill(0)
            }
        }
    }

    override suspend fun commit(operationId: String): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            log.i { "[MLS-DIAG] commit start operation=${operationId.diagId()}" }
            val bound = preparedOperations[operationId] ?: run {
                log.e { "[MLS-DIAG] commit refused code=${MlsFailureCode.OperationUnavailable.value}" }
                return@withLock false
            }
            if (!isCurrentBinding(bound)) {
                log.e { "[MLS-DIAG] commit refused code=${MlsFailureCode.StaleBinding.value}" }
                return@withLock false
            }
            try {
                bound.processor.commitApplicationMessage(operationId)
                preparedOperations.remove(operationId)
                log.i { "[MLS-DIAG] native commit succeeded operation=${operationId.diagId()}" }
                true
            } catch (cancelled: CancellationException) {
                log.w {
                    "[MLS-DIAG] native commit cancelled code=${cancelled.androidMlsFailureCode().value} " +
                        "operation=${operationId.diagId()}"
                }
                throw cancelled
            } catch (error: Throwable) {
                // Native source retains the candidate after an ambiguous host failure but refuses
                // replay or discard on that processor. This needs rebuilt platform binaries and
                // does not provide restart-safe or cross-processor reconciliation.
                log.e {
                    "[MLS-DIAG] native commit failed code=${error.androidMlsFailureCode().value} " +
                        "operation=${operationId.diagId()}"
                }
                false
            }
        }
    }

    override suspend fun confirmCommitted(
        groupId: ByteArray,
        serializedGroupState: ByteArray,
    ): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            log.i {
                "[MLS-DIAG] confirm start groupBytes=${groupId.size} stateBytes=${serializedGroupState.size}"
            }
            val ownerId = owner.userId.value ?: run {
                log.e { "[MLS-DIAG] confirm refused code=${MlsFailureCode.OwnerUnavailable.value}" }
                return@withLock false
            }
            val generation = owner.generation.value
            val deviceId = runCatching { identity.deviceInfo().deviceId }.getOrNull() ?: run {
                log.e { "[MLS-DIAG] confirm refused code=${MlsFailureCode.DeviceIdentityUnavailable.value}" }
                return@withLock false
            }
            val bound = processor?.takeIf {
                it.ownerId == ownerId && it.deviceId == deviceId && it.generation == generation
            } ?: run {
                processor = null
                preparedOperations.clear()
                factory.openNativeOutgoingProcessor(ownerId, deviceId)?.let {
                    BoundProcessor(ownerId, generation, deviceId, it).also { next -> processor = next }
                }
            } ?: run {
                log.e { "[MLS-DIAG] confirm refused code=${MlsFailureCode.ProviderUnavailable.value}" }
                return@withLock false
            }
            if (!isCurrentBinding(bound)) {
                log.e { "[MLS-DIAG] confirm refused code=${MlsFailureCode.StaleBinding.value}" }
                return@withLock false
            }
            val nativeGroupId = groupId.copyOf()
            val nativeState = serializedGroupState.copyOf()
            try {
                val confirmed = bound.processor.confirmApplicationMessage(nativeGroupId, nativeState)
                log.i { "[MLS-DIAG] native confirm returned confirmed=$confirmed" }
                confirmed
            } catch (cancelled: CancellationException) {
                log.w {
                    "[MLS-DIAG] native confirm cancelled code=${cancelled.androidMlsFailureCode().value}"
                }
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native confirm failed code=${error.androidMlsFailureCode().value}"
                }
                false
            } finally {
                nativeGroupId.fill(0)
                nativeState.fill(0)
            }
        }
    }

    override suspend fun discard(operationId: String): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            log.i { "[MLS-DIAG] discard start operation=${operationId.diagId()}" }
            val bound = preparedOperations[operationId] ?: run {
                log.w { "[MLS-DIAG] discard refused code=${MlsFailureCode.OperationUnavailable.value}" }
                return@withLock false
            }
            if (!isCurrentBinding(bound)) {
                log.w { "[MLS-DIAG] discard refused code=${MlsFailureCode.StaleBinding.value}" }
                return@withLock false
            }
            try {
                bound.processor.discardApplicationMessage(operationId)
                preparedOperations.remove(operationId)
                log.i { "[MLS-DIAG] native discard succeeded operation=${operationId.diagId()}" }
                true
            } catch (cancelled: CancellationException) {
                log.w {
                    "[MLS-DIAG] native discard cancelled code=${cancelled.androidMlsFailureCode().value} " +
                        "operation=${operationId.diagId()}"
                }
                throw cancelled
            } catch (error: Throwable) {
                log.e {
                    "[MLS-DIAG] native discard failed code=${error.androidMlsFailureCode().value} " +
                        "operation=${operationId.diagId()}"
                }
                false
            }
        }
    }

    private fun processorFor(ownerId: String, localDeviceId: String): BoundProcessor? {
        val generation = owner.generation.value
        val current = processor
        if (current != null &&
            current.ownerId == ownerId &&
            current.deviceId == localDeviceId &&
            current.generation == generation
        ) return current
        processor = null
        preparedOperations.clear()
        lifecycleOperations.clear()
        log.i {
            "[MLS-DIAG] opening native outgoing processor owner=${ownerId.diagId()} " +
                "device=${localDeviceId.diagId()} generation=$generation"
        }
        val nativeProcessor = factory.openNativeOutgoingProcessor(ownerId, localDeviceId) ?: run {
            log.e {
                "[MLS-DIAG] native outgoing processor construction returned null " +
                    "code=${MlsFailureCode.ProviderUnavailable.value}"
            }
            return null
        }
        return BoundProcessor(ownerId, generation, localDeviceId, nativeProcessor).also { next ->
            processor = next
            log.i { "[MLS-DIAG] native outgoing processor ready" }
        }
    }

    private fun isCurrentBinding(bound: BoundProcessor): Boolean =
        processor === bound &&
            owner.userId.value == bound.ownerId &&
            owner.generation.value == bound.generation &&
            runCatching { identity.deviceInfo().deviceId == bound.deviceId }.getOrDefault(false)

    private data class BoundProcessor(
        val ownerId: String,
        val generation: Long,
        val deviceId: String,
        val processor: uniffi.metochat_mls_core.MlsNativeOutgoingProcessor,
    )
}
