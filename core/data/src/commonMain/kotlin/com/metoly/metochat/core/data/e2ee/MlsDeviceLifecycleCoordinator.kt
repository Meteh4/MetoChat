@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.MlsProposalIntent
import com.metoly.metochat.core.data.device.DeviceBindingFormat
import com.metoly.metochat.core.data.device.DeviceKeyRecord
import com.metoly.metochat.core.data.device.DeviceLifecycle
import com.metoly.metochat.core.data.device.KeyHistoryRepository
import com.metoly.metochat.core.data.device.MlsConversationDeviceEntry
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.MlsGroupCommitEvent
import com.metoly.metochat.core.data.device.MlsGroupCommitReceipt
import com.metoly.metochat.core.data.device.MlsKeyPackageEntry
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * ADR 0078 §1's stock policy, read from the mailbox the coordinator already loads (P03-019).
 *
 * `get_mls_key_packages` intentionally lists a device's own unclaimed packages as well, so "am I low on
 * stock?" is answered from data this send already holds — no extra round-trip on the outgoing path. The
 * ceiling that keeps a client from flooding the mailbox is the server's, not ours
 * (`20270118130100_mls_key_package_publish_quota.sql`, `EE026`).
 */
internal const val MlsKeyPackageLowStockThreshold = 10

/** ADR 0078 §1: a low mailbox is topped up toward this many unclaimed packages. */
internal const val MlsKeyPackageStockTarget = 25

/**
 * Rounds per send. Each round is a native provisioning call plus a publication RPC, so the burst stays
 * small on the outgoing path and repeated sends converge on the target instead of one slow first send.
 */
internal const val MlsKeyPackageReplenishRoundsPerPass = 3

/** Result of handling one ordered group-commit candidate without conflating rejection with I/O failure. */
internal sealed interface MlsAcceptedGroupCommitResult {
    /** Native OpenMLS verified and durably applied this event at [epoch]. */
    data class Applied(val epoch: Long, val joinedWelcome: Boolean = false) : MlsAcceptedGroupCommitResult

    /** This event has no Welcome for a device that has not joined this group. */
    data object Skipped : MlsAcceptedGroupCommitResult

    /** Native OpenMLS rejected the candidate without changing the durable group state. */
    data object Rejected : MlsAcceptedGroupCommitResult

    /** Independently pinned peer echo disagreed at the just-applied epoch; callers must fail closed. */
    data class ForkSuspected(val epoch: Long, val peerDeviceCount: Int) : MlsAcceptedGroupCommitResult

    /** The candidate could not safely be assessed or its post-apply bookkeeping failed. */
    data object Refused : MlsAcceptedGroupCommitResult
}

/**
 * Owner/device lifecycle gate used by the production outgoing route.
 *
 * Native OpenMLS is the only place that creates credentials, KeyPackages, groups, and commits.
 * This coordinator only transports public material across the DS boundary and insists on the
 * returned exact epoch/hash receipt before asking native code to merge a membership mutation.
 */
internal class MlsDeviceLifecycleCoordinator(
    private val source: MlsDeviceDirectorySource,
    private val native: MlsNativeOutgoingAdapter,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val keyHistory: KeyHistoryRepository,
    private val acknowledgements: MlsWelcomeAcknowledgementStore,
    private val ioDispatcher: CoroutineDispatcher,
    /**
     * Local per-leaf report of the epoch this installation joined at (P03-046). Recording is
     * best-effort: a store that cannot write leaves the join itself unchanged.
     */
    private val leafProcessing: MlsLeafProcessingStore = UnavailableMlsLeafProcessingStore,
    private val selfUpdateSchedules: MlsSelfUpdateCadenceStore = UnavailableMlsSelfUpdateCadenceStore,
    private val nowMillis: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    /**
     * Durable ADR 0078 §2 verdicts that the fork-recovery coordinator reads (P04-059). Recording
     * is best-effort like the incident row in the echo comparison below: a store that cannot
     * write leaves the detected divergence itself unchanged. The in-memory fallback exists for
     * tests and unwired targets; Koin supplies the protected store in production.
     */
    private val suspicions: MlsForkSuspicionStore = InMemoryMlsForkSuspicionStore(),
) : MlsOutgoingLifecycle, MlsIncomingLifecycle, MlsSelfUpdateProbe {

    private val log = Logger.withTag("MlsLifecycle")
    private val transportBase64 = Base64.Default
    private val groupIdBase64 = Base64.Default
    /** Serializes catch-up, Welcome recovery, and owner-side membership preparation. */
    private val lifecycleMutex = Mutex()
    private val observedForks = MlsObservedForkBarrier()
    private val uncertainCommits = MlsUncertainCommitBarrier()

    private suspend fun <T> withLifecycleLock(block: suspend () -> T): T {
        lifecycleMutex.lock()
        return try {
            block()
        } finally {
            lifecycleMutex.unlock()
        }
    }

    /** Kept until native commit succeeds; a DS acceptance is never followed by discard. */
    private var acceptedPending: AcceptedPending? = null

    private data class AcceptedPending(
        val accountId: String,
        val deviceId: String,
        val operationId: String,
        val epoch: Long,
        val commitHash: ByteArray,
        val echoEvent: MlsGroupCommitEvent,
        val conversationId: String? = null,
        val recovery: Boolean = false,
        val selfUpdate: Boolean = false,
    ) {
        fun clear() = commitHash.fill(0)
    }

    override suspend fun ensureConversation(conversationId: String): MlsOutgoingConversation? = withContext(ioDispatcher) {
        withLifecycleLock {
        val accountId = owner.userId.value?.takeIf { it.isNotBlank() } ?: run {
            log.w { "[MLS-DIAG] conversation preparation stopped stage=owner code=${MlsFailureCode.OwnerUnavailable.value}" }
            return@withLifecycleLock null
        }
        val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: run {
                log.w { "[MLS-DIAG] conversation preparation stopped stage=device_identity code=${MlsFailureCode.DeviceIdentityUnavailable.value}" }
                return@withLifecycleLock null
            }
        if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock null
        // A native join may already be durable while the previous process died before the DS ack
        // RPC returned. Retry that exact receipt before creating or advancing any new membership
        // state; never replay the Welcome to recover an acknowledgement.
        if (!retryPendingAcknowledgements()) {
            log.w { "[MLS-DIAG] conversation preparation stopped stage=pending_acknowledgement code=${MlsFailureCode.ConfirmationUnknown.value}" }
            return@withLifecycleLock null
        }

        val accepted = acceptedPending
        if (accepted != null) {
            if (accepted.accountId != accountId || accepted.deviceId != deviceId) {
                // The native processor is owner/device-bound; an acceptance from a previous
                // identity can no longer be committed and must not survive the transition.
                accepted.clear()
                acceptedPending = null
                log.w { "[MLS-DIAG] conversation preparation stopped stage=stale_pending_group code=${MlsFailureCode.StaleBinding.value}" }
                return@withLifecycleLock null
            }
            if (accepted.conversationId != null && accepted.conversationId != conversationId) {
                log.w { "[MLS-DIAG] conversation preparation stopped stage=other_pending_group code=${MlsFailureCode.ConfirmationUnknown.value}" }
                return@withLifecycleLock null
            }
            if (!uncertainCommits.begin(accountId, deviceId, conversationId)) return@withLifecycleLock null
            val committed = native.commitGroupChecked(
                operationId = accepted.operationId,
                acceptedEpoch = accepted.epoch,
                acceptedCommitHash = accepted.commitHash.copyOf(),
            )
            // Only applied or demonstrably not-started calls allow the quarantine to be released.
            if (committed != MlsGroupCommitFlushResult.Unknown) {
                uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
            }
            if (committed != MlsGroupCommitFlushResult.Applied) {
                log.w { "[MLS-DIAG] conversation preparation stopped stage=pending_group_flush code=${MlsFailureCode.ProviderUnavailable.value}" }
                return@withLifecycleLock null
            }
            // Native has committed; always clear the accepted receipt, even on cancellation.
            val divergent = try {
                accepted.conversationId?.let { acceptedConversation ->
                    publishLocallyAcceptedGroupStateEcho(
                        conversationId = acceptedConversation,
                        accountId = accountId,
                        deviceId = deviceId,
                        event = accepted.echoEvent,
                    )
                } == true
            } finally {
                accepted.clear()
                acceptedPending = null
            }
            if (divergent) return@withLifecycleLock null
        }

        val entries = when (val result = source.loadDirectory(accountId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> {
                log.w { "[MLS-DIAG] lifecycle directory unavailable code=${MlsFailureCode.RemoteRefused.value}" }
                return@withLifecycleLock null
            }
        }
        val own = entries
            .filter { it.binding.deviceId == deviceId }
            .maxByOrNull { it.version }
        val keyVersion = own?.version ?: 1
        val challenge = when (val result = source.requestChallenge(deviceId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> {
                log.w { "[MLS-DIAG] lifecycle challenge unavailable code=${MlsFailureCode.RemoteRefused.value}" }
                return@withLifecycleLock null
            }
        }
        val material = try {
            native.provisionDevice(accountId, deviceId, keyVersion.toLong(), challenge)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: run {
            log.w { "[MLS-DIAG] conversation preparation stopped stage=credential_provisioning code=${MlsFailureCode.ProviderUnavailable.value}" }
            return@withLifecycleLock null
        }

        try {
            val fingerprint = material.fingerprint.decodeToString().takeIf { it.isNotBlank() }
                ?: run {
                    log.w { "[MLS-DIAG] conversation preparation stopped stage=credential_fingerprint code=${MlsFailureCode.CredentialUnavailable.value}" }
                    return@withLifecycleLock null
                }
            if (own != null && own.binding.signingKeyFingerprint != fingerprint) {
                // A native vault reset or key mismatch is a new credential, not an opportunity to
                // overwrite an approved row. Rotation needs a separate owner decision.
                log.e { "[MLS-DIAG] native credential does not match directory fingerprint code=${MlsFailureCode.CredentialUnavailable.value}" }
                return@withLifecycleLock null
            }
            if (own == null) {
                val registered = source.registerDeviceAttempt(
                    deviceId = deviceId,
                    keyVersion = keyVersion,
                    ciphersuite = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
                    signingKeyFingerprint = fingerprint,
                    leafPublicKey = transportBase64.encode(material.publicKey),
                    bindingSignature = transportBase64.encode(material.bindingSignature),
                    proofSignature = transportBase64.encode(material.proofSignature),
                    challenge = challenge,
                )
                if (!registered.accepted) {
                    // Three different owner actions used to print identically: an unsupported suite (a build
                    // problem), an identity conflict (a device already paired) and an expired challenge (nothing
                    // to fix). `retryable` says whether the next attempt can help at all.
                    log.w {
                        "[MLS-DIAG] native credential registration refused code=${registered.refusalCode.value} " +
                            "retryable=${!registered.permanent}"
                    }
                    return@withLifecycleLock null
                }
            }
            val published = source.publishKeyPackageAttempt(
                deviceId = deviceId,
                keyVersion = keyVersion,
                ciphersuite = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
                keyPackage = transportBase64.encode(material.keyPackage),
            )
            if (!published.accepted) {
                // `retryable=false` here is an instruction, not a detail: the credential, the suite or the
                // quota is wrong, and no resume will change that, so the owner has to read which.
                log.w {
                    "[MLS-DIAG] KeyPackage publication refused code=${published.refusalCode.value} " +
                        "retryable=${!published.permanent}"
                }
                return@withLifecycleLock null
            }
            // Authentication/registration never activates a device. An owner-approved pairing or
            // recovery transition must be observed before this installation may send.
            if (own?.lifecycle != DeviceLifecycle.Active) {
                log.i { "[MLS-DIAG] device is not active; MLS send remains blocked code=${MlsFailureCode.ProviderUnavailable.value}" }
                return@withLifecycleLock null
            }

            // Do not try to read accepted group events until this device is active. An unregistered
            // installation may be refused by the DS at this boundary; doing this first used to block
            // that installation before it could request a challenge or register. Once active, catch
            // up before any native group operation so sender and receiver share the durable event stream.
            if (!synchronizeAcceptedEventsLocked(conversationId)) {
                log.w { "[MLS-DIAG] conversation preparation stopped stage=accepted_event_sync code=${MlsFailureCode.ProviderUnavailable.value}" }
                return@withLifecycleLock null
            }

            val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
                is AppResult.Success -> result.data.takeIf { it.isNotBlank() }
                is AppResult.Failure -> null
            } ?: run {
                log.w { "[MLS-DIAG] conversation preparation stopped stage=group_id code=${MlsFailureCode.RemoteRefused.value}" }
                return@withLifecycleLock null
            }
            val groupId = try {
                groupIdBase64.decode(groupIdText)
            } catch (_: IllegalArgumentException) {
                log.e { "[MLS-DIAG] DS returned malformed opaque GroupId code=${MlsFailureCode.InvalidInput.value}" }
                return@withLifecycleLock null
            }
            if (groupId.isEmpty() || groupId.size > 255) {
                groupId.fill(0)
                log.w { "[MLS-DIAG] conversation preparation stopped stage=group_id_validation code=${MlsFailureCode.InvalidInput.value}" }
                return@withLifecycleLock null
            }

            val packageRows = try {
                when (val result = source.loadKeyPackages(conversationId)) {
                    is AppResult.Success -> result.data
                    is AppResult.Failure -> {
                        groupId.fill(0)
                        log.w { "[MLS-DIAG] KeyPackage mailbox unavailable code=${MlsFailureCode.RemoteRefused.value}" }
                        return@withLifecycleLock null
                    }
                }
            } catch (error: Throwable) {
                groupId.fill(0)
                throw error
            }
            // P03-019: low stock is checked here because this read already carries the device's own
            // packages. Best-effort by design — a top-up that cannot finish must not fail the send.
            replenishOwnKeyPackagesLocked(accountId, deviceId, conversationId, packageRows)
            // Native validates the packages and returns the exact encodings represented by the
            // commit. The DS claim RPC must receive only that returned subset; sending every mailbox
            // row would consume packages that were already present in the local tree.
            val packageBytes = mutableListOf<ByteArray>()
            packageRows
                // Every approved installation is an MLS leaf, including another device of the
                // sender's account. Exclude only this installation; native signature/binding
                // validation remains authoritative for every selected package.
                .filter { it.deviceId != deviceId }
                .distinctBy { it.accountId to it.deviceId }
                .forEach { row ->
                    try {
                        packageBytes += transportBase64.decode(row.keyPackage)
                    } catch (_: IllegalArgumentException) {
                        log.w { "[MLS-DIAG] malformed mailbox KeyPackage skipped code=${MlsFailureCode.InvalidInput.value}" }
                    }
                }
            val group = try {
                native.ensureGroup(
                    accountId = accountId,
                    deviceId = deviceId,
                    groupId = groupId,
                    memberKeyPackages = packageBytes,
                )
            } catch (cancelled: CancellationException) {
                groupId.fill(0)
                throw cancelled
            } catch (_: Throwable) {
                null
            } finally {
                packageBytes.forEach { it.fill(0) }
            } ?: run {
                groupId.fill(0)
                log.w { "[MLS-DIAG] conversation preparation stopped stage=native_group_lifecycle code=${MlsFailureCode.ProviderUnavailable.value}" }
                return@withLifecycleLock null
            }

            try {
                // No membership mutation means the owner-only group is already locally durable.
                if (group.operationId.isBlank()) {
                    return@withLifecycleLock if (group.commit.isEmpty() && group.welcomes.isEmpty()) {
                        resolveOutgoingConversationLocked(
                            conversationId = conversationId,
                            accountId = accountId,
                            deviceId = deviceId,
                            groupId = groupId,
                        )
                    } else {
                        log.w { "[MLS-DIAG] conversation preparation stopped stage=owner_group_shape code=${MlsFailureCode.InvalidInput.value}" }
                        null
                    }
                }
                if (
                    group.epoch < 1 ||
                    group.commit.isEmpty() ||
                    group.commitHash.size != 32 ||
                    group.welcomes.size != 1 ||
                    group.selectedKeyPackages.size > 64
                ) {
                    native.discardGroup(group.operationId)
                    log.w { "[MLS-DIAG] conversation preparation stopped stage=membership_commit_shape code=${MlsFailureCode.InvalidInput.value}" }
                    return@withLifecycleLock null
                }
                val selectedPackageStrings = group.selectedKeyPackages.map { packageBytes ->
                    transportBase64.encode(packageBytes)
                }
                val localHash = group.commitHash.copyOf()
                if (!uncertainCommits.begin(accountId, deviceId, conversationId)) {
                    native.discardGroup(group.operationId) // no request was sent
                    localHash.fill(0)
                    return@withLifecycleLock null
                }
                val receipt = try {
                    when (val result = source.acceptGroupCommit(
                        conversationId = conversationId,
                        groupId = groupIdText,
                        epoch = group.epoch,
                        commit = transportBase64.encode(group.commit),
                        commitHash = localHash.toLowerHex(),
                        welcome = transportBase64.encode(group.welcomes.single()),
                        senderDeviceId = deviceId,
                        keyPackages = selectedPackageStrings,
                        claimedPriorEpoch = group.epoch - 1,
                    )) {
                        is AppResult.Success -> result.data
                        is AppResult.Failure -> {
                            // The server may have committed before the response was lost. Keep staging and quarantine.
                            localHash.fill(0)
                            log.w { "[MLS-DIAG] conversation preparation stopped stage=group_commit_acceptance code=${MlsFailureCode.ConfirmationUnknown.value}" }
                            return@withLifecycleLock null
                        }
                    }
                } catch (failure: Throwable) {
                    localHash.fill(0)
                    throw failure
                }
                if (
                    receipt.receiptId.isBlank() ||
                    receipt.groupId != groupIdText ||
                    receipt.epoch != group.epoch ||
                    receipt.claimedPriorEpoch != group.epoch - 1 ||
                    receipt.commitSeq < 1 ||
                    receipt.supersedesSeq != null ||
                    receipt.acceptedAt.isBlank() ||
                    !receipt.commitHash.equals(localHash.toLowerHex(), ignoreCase = true)
                ) {
                    // A mismatched receipt is an unknown outcome, not authority to merge or discard.
                    localHash.fill(0)
                    log.e { "[MLS-DIAG] DS receipt did not match the staged native commit code=${MlsFailureCode.ConfirmationUnknown.value}" }
                    return@withLifecycleLock null
                }
                val committed = try {
                    native.commitGroupChecked(
                        operationId = group.operationId,
                        acceptedEpoch = receipt.epoch,
                        acceptedCommitHash = localHash.copyOf(),
                    )
                } catch (failure: Throwable) {
                    localHash.fill(0)
                    throw failure
                }
                if (committed != MlsGroupCommitFlushResult.Applied) {
                    acceptedPending = AcceptedPending(
                        accountId,
                        deviceId,
                        group.operationId,
                        group.epoch,
                        localHash,
                        echoEvent = receipt.toEchoEvent(accountId, deviceId),
                        conversationId = conversationId,
                    )
                    if (committed == MlsGroupCommitFlushResult.NotStarted) {
                        uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                    }
                    log.w { "[MLS-DIAG] conversation preparation stopped stage=accepted_commit_flush code=${MlsFailureCode.ProviderUnavailable.value}" }
                    return@withLifecycleLock null
                }
                uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                val divergent = try {
                    publishLocallyAcceptedGroupStateEcho(
                        conversationId = conversationId,
                        accountId = accountId,
                        deviceId = deviceId,
                        event = receipt.toEchoEvent(accountId, deviceId),
                    )
                } finally {
                    localHash.fill(0)
                }
                if (divergent) return@withLifecycleLock null
                resolveOutgoingConversationLocked(
                    conversationId = conversationId,
                    accountId = accountId,
                    deviceId = deviceId,
                    groupId = groupId,
                )
            } finally {
                group.clear()
                groupId.fill(0)
            }
        } finally {
            material.clear()
        }
        }
    }

    private fun observeDirectoryKeyHistory(
        directory: List<MlsConversationDeviceEntry>,
    ): Set<String> {
        val currentEntries = directory
            .groupBy { it.accountId to it.deviceId }
            .values
            .mapNotNull { rows -> rows.maxByOrNull { it.keyVersion } }
        currentEntries.forEach { entry ->
            keyHistory.observe(
                DeviceKeyRecord(
                    accountId = entry.accountId,
                    deviceId = entry.deviceId,
                    keyVersion = entry.keyVersion,
                    signingKeyFingerprint = entry.signingKeyFingerprint,
                ),
            )
        }
        return currentEntries
            .filter { entry ->
                keyHistory.hasUnapprovedChange(
                    DeviceKeyRecord(
                        accountId = entry.accountId,
                        deviceId = entry.deviceId,
                        keyVersion = entry.keyVersion,
                        signingKeyFingerprint = entry.signingKeyFingerprint,
                    ),
                )
            }
            .mapTo(linkedSetOf()) { it.deviceId }
    }

    /**
     * Resolves the committed leaf set only after native lifecycle work has caught up. The native
     * BasicCredential projection and epoch are compared with the current conversation directory;
     * a revoked/pending leaf therefore cannot be hidden by simply filtering the next KeyPackage.
     */
    private suspend fun resolveOutgoingConversationLocked(
        conversationId: String,
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): MlsOutgoingConversation? {
        val checkpointGroupId = groupId.copyOf()
        val nativeLifecycle = try {
            // Re-enter native lifecycle with no packages. This is a read/validation operation for
            // an existing group and returns the exact public leaf projection from the same provider
            // that will encrypt the application message; it never consumes a mailbox package.
            native.ensureGroup(
                accountId = accountId,
                deviceId = deviceId,
                groupId = checkpointGroupId,
                memberKeyPackages = emptyList(),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } finally {
            checkpointGroupId.fill(0)
        }
        nativeLifecycle ?: run {
            log.w { "[MLS-DIAG] committed leaf checkpoint unavailable code=${MlsFailureCode.ProviderUnavailable.value}" }
            return null
        }
        val nativeLeafSet = try {
            MlsNativeCommittedLeafSetCodec.parse(nativeLifecycle.committedLeafSet)
                ?.takeIf { it.epoch == nativeLifecycle.epoch }
        } finally {
            nativeLifecycle.clear()
        } ?: run {
            log.w { "[MLS-DIAG] native committed leaf projection malformed code=${MlsFailureCode.InvalidInput.value}" }
            return null
        }
        val directory = when (val result = source.loadConversationDevices(conversationId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> {
                log.w { "[MLS-DIAG] committed leaf directory unavailable code=${MlsFailureCode.RemoteRefused.value}" }
                return null
            }
        }
        val credentialReviewDeviceIds = try {
            observeDirectoryKeyHistory(directory)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            log.w { "[MLS-DIAG] committed leaf key history unavailable code=${MlsFailureCode.CredentialUnavailable.value}" }
            return null
        }
        val checkpoint = resolveCommittedLeafSet(
            directory = directory,
            native = nativeLeafSet,
            credentialReviewDeviceIds = credentialReviewDeviceIds,
        ) ?: run {
            log.w { "[MLS-DIAG] committed leaf set does not match active directory code=${MlsFailureCode.InvalidInput.value}" }
            return null
        }
        return MlsOutgoingConversation(groupId, checkpoint)
    }

    /** Rechecks the directory/epoch checkpoint after native preparation and before the atomic write. */
    override suspend fun validateCommittedLeafSet(
        conversationId: String,
        groupId: ByteArray,
        checkpoint: MlsCommittedLeafSetCheckpoint,
        candidateEpoch: Long,
    ): Boolean = withContext(ioDispatcher) {
        withLifecycleLock {
            val accountId = owner.userId.value?.takeIf { it.isNotBlank() } ?: return@withLifecycleLock false
            val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: return@withLifecycleLock false
            if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock false
            val epochGroupId = groupId.copyOf()
            val currentEpoch = try {
                when (val epoch = native.currentGroupEpoch(accountId, deviceId, epochGroupId)) {
                    is MlsNativeGroupEpoch.Present -> epoch.value
                    MlsNativeGroupEpoch.Missing,
                    MlsNativeGroupEpoch.Unavailable,
                    -> return@withLifecycleLock false
                }
            } finally {
                epochGroupId.fill(0)
            }
            val directory = when (val result = source.loadConversationDevices(conversationId)) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> return@withLifecycleLock false
            }
            val credentialReviewDeviceIds = try {
                observeDirectoryKeyHistory(directory)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                return@withLifecycleLock false
            }
            val refreshed = directoryLeafSet(
                directory = directory,
                epoch = currentEpoch,
                credentialReviewDeviceIds = credentialReviewDeviceIds,
            ) ?: return@withLifecycleLock false
            refreshed.epoch == candidateEpoch &&
                refreshed.sameMembership(checkpoint) &&
                !refreshed.hasCredentialReview()
        }
    }

    /** Applies one already accepted DS event on a recipient device. */
    suspend fun joinAcceptedEvent(
        conversationId: String,
        event: MlsGroupCommitEvent,
        ratchetTree: ByteArray = ByteArray(0),
    ): Boolean {
        val ownerId = owner.userId.value?.takeIf { it.isNotBlank() } ?: return false
        val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return false
        // Release the lifecycle lock before staging the immediate self-update: proposal dispatch uses
        // the same lock and must not re-enter it from the Welcome application path.
        val result = withLifecycleLock {
            if (suspendRunCatching { incomingIdentityMatches(ownerId, deviceId) }.getOrNull() != true) MlsAcceptedGroupCommitResult.Refused
            else joinAcceptedEventInternal(conversationId, event, ratchetTree)
        }
        if (result !is MlsAcceptedGroupCommitResult.Applied && result != MlsAcceptedGroupCommitResult.Skipped) return false
        if (result is MlsAcceptedGroupCommitResult.Applied && result.joinedWelcome) {
            if (!incomingPostflight(ownerId, deviceId, conversationId)) return false
            attemptImmediateSelfUpdate(conversationId, force = true)
        }
        // The event may already be applied even when the immediate update observes a fork or an
        // uncertain accept/flush. Do not report readiness to the caller in that situation.
        return incomingPostflight(ownerId, deviceId, conversationId)
    }

    private suspend fun joinAcceptedEventInternal(
        conversationId: String,
        event: MlsGroupCommitEvent,
        ratchetTree: ByteArray,
    ): MlsAcceptedGroupCommitResult = withContext(ioDispatcher) {
        val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
            ?: return@withContext MlsAcceptedGroupCommitResult.Refused
        val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return@withContext MlsAcceptedGroupCommitResult.Refused
        if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withContext MlsAcceptedGroupCommitResult.Refused
        val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return@withContext MlsAcceptedGroupCommitResult.Refused
        }
        if (
            groupIdText != event.groupId ||
            event.receiptId.isBlank() ||
            event.senderAccountId.isBlank() ||
            event.senderDeviceId.isBlank() ||
            event.epoch < 1 ||
            event.commitSeq < 1 ||
            event.claimedPriorEpoch < 0 ||
            event.claimedPriorEpoch == Long.MAX_VALUE ||
            event.epoch != event.claimedPriorEpoch + 1 ||
            event.supersedesSeq?.let { it < 1 || it >= event.commitSeq } == true ||
            event.supersededBySeq?.let { it <= event.commitSeq } == true
        ) return@withContext MlsAcceptedGroupCommitResult.Refused

        // The DS marks rows named by a later supersede pointer. Refuse before decoding the Commit,
        // Welcome, or group id: a superseded Welcome must never initialize this member.
        if (event.supersededBySeq != null) {
            log.w {
                "[MLS-DIAG] superseded group Commit skipped seq=${event.commitSeq} " +
                    "code=${MlsFailureCode.GroupCommitSuperseded.value}"
            }
            return@withContext MlsAcceptedGroupCommitResult.Skipped
        }

        // An empty recipient set is a real no-Welcome commit (for example an Update or Remove),
        // not a broadcast Welcome. A device without local group state can only join a Welcome
        // explicitly addressed to this device; an existing member processes every Commit.
        val targetedToThisDevice = event.recipientDeviceIds.contains(deviceId)
        val groupIdForEpoch = runCatching { groupIdBase64.decode(groupIdText) }.getOrNull()
            ?: return@withContext MlsAcceptedGroupCommitResult.Refused
        val localEpoch = try {
            when (val epoch = native.currentGroupEpoch(accountId, deviceId, groupIdForEpoch.copyOf())) {
                is MlsNativeGroupEpoch.Present -> epoch.value
                MlsNativeGroupEpoch.Missing -> null
                MlsNativeGroupEpoch.Unavailable -> return@withContext MlsAcceptedGroupCommitResult.Refused
            }
        } finally {
            groupIdForEpoch.fill(0)
        }
        if (localEpoch == null && !targetedToThisDevice) return@withContext MlsAcceptedGroupCommitResult.Skipped

        // Acknowledgement state is needed only for a device that is joining from a Welcome. Existing
        // group members apply the authenticated Commit but are not Welcome recipients.
        val expectedAcknowledgement = if (targetedToThisDevice) {
            MlsWelcomeAcknowledgement(
                conversationId = conversationId,
                receiptId = event.receiptId,
                groupId = event.groupId,
                epoch = event.epoch,
                commitHash = event.commitHash.lowercase(),
                deviceId = deviceId,
            )
        } else {
            null
        }
        when (val pending = acknowledgements.pending()) {
            MlsWelcomeAcknowledgementPending.Unavailable -> return@withContext MlsAcceptedGroupCommitResult.Refused
            is MlsWelcomeAcknowledgementPending.Available -> {
                val matching = expectedAcknowledgement?.let { expected ->
                    pending.entries.firstOrNull { it.sameReceipt(expected) }
                }
                if (matching?.joined == true) {
                    // Native state is already durable; retry only the exact DS acknowledgement and
                    // the best-effort signed state echo for this accepted event.
                    return@withContext if (acknowledgeWelcome(matching)) {
                        val comparison = publishAcceptedGroupStateEcho(
                            conversationId = conversationId,
                            accountId = accountId,
                            deviceId = deviceId,
                            event = event,
                        )
                        if (comparison is MlsGroupStateEchoComparison.Divergent) {
                            MlsAcceptedGroupCommitResult.ForkSuspected(
                                epoch = comparison.epoch,
                                peerDeviceCount = comparison.divergentPeerDevices.size,
                            )
                        } else {
                            MlsAcceptedGroupCommitResult.Applied(event.epoch, joinedWelcome = true)
                        }
                    } else {
                        MlsAcceptedGroupCommitResult.Refused
                    }
                }
                var allAcknowledged = true
                pending.entries
                    .filter { it.joined }
                    .forEach { entry ->
                        if (!acknowledgeWelcome(entry)) allAcknowledged = false
                    }
                if (!allAcknowledged) return@withContext MlsAcceptedGroupCommitResult.Refused
            }
        }

        if (localEpoch == null && expectedAcknowledgement != null && !ensureLocalKeyPackage(accountId, deviceId).accepted) {
            return@withContext MlsAcceptedGroupCommitResult.Refused
        }

        val groupId = runCatching { groupIdBase64.decode(groupIdText) }.getOrNull()
            ?: return@withContext MlsAcceptedGroupCommitResult.Refused
        val commit = runCatching { transportBase64.decode(event.commit) }.getOrNull() ?: run {
            groupId.fill(0)
            return@withContext MlsAcceptedGroupCommitResult.Refused
        }
        val commitHash = event.commitHash.hexToBytes()?.takeIf { it.size == 32 } ?: run {
            groupId.fill(0)
            commit.fill(0)
            return@withContext MlsAcceptedGroupCommitResult.Refused
        }
        val welcome = if (localEpoch == null) {
            // This is the one path that consumes Welcome bytes. A redacted or empty Welcome for
            // an addressed device is a transport refusal, not a candidate that may be skipped.
            if (event.welcome.isBlank()) {
                log.w {
                    "[MLS-DIAG] MLS group commit welcome missing while needed epoch=${event.epoch} " +
                        "code=${MlsFailureCode.GroupCommitWelcomeRedacted.value}"
                }
                groupId.fill(0)
                commit.fill(0)
                commitHash.fill(0)
                return@withContext MlsAcceptedGroupCommitResult.Refused
            }
            runCatching { transportBase64.decode(event.welcome) }.getOrNull() ?: run {
                groupId.fill(0)
                commit.fill(0)
                commitHash.fill(0)
                return@withContext MlsAcceptedGroupCommitResult.Refused
            }
        } else {
            ByteArray(0)
        }

        expectedAcknowledgement?.let { expected ->
            when (acknowledgements.enqueue(expected)) {
                MlsWelcomeAcknowledgementMutation.Applied,
                MlsWelcomeAcknowledgementMutation.AlreadyExists -> Unit
                MlsWelcomeAcknowledgementMutation.Conflict,
                MlsWelcomeAcknowledgementMutation.InvalidInput,
                MlsWelcomeAcknowledgementMutation.Unavailable -> {
                    groupId.fill(0)
                    welcome.fill(0)
                    commit.fill(0)
                    commitHash.fill(0)
                    return@withContext MlsAcceptedGroupCommitResult.Refused
                }
            }
        }

        val nativeOutcome = try {
            if (localEpoch == null) {
                native.joinGroup(
                    accountId = accountId,
                    deviceId = deviceId,
                    groupId = groupId,
                    welcome = welcome,
                    ratchetTree = ratchetTree,
                    acceptedEpoch = event.epoch,
                    acceptedCommit = commit,
                    acceptedCommitHash = commitHash,
                    expectedSenderAccountId = event.senderAccountId,
                    expectedSenderDeviceId = event.senderDeviceId,
                )
            } else {
                native.processExistingGroupCommit(
                    accountId = accountId,
                    deviceId = deviceId,
                    groupId = groupId,
                    acceptedEpoch = event.epoch,
                    acceptedCommit = commit,
                    acceptedCommitHash = commitHash,
                    expectedSenderAccountId = event.senderAccountId,
                    expectedSenderDeviceId = event.senderDeviceId,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            MlsNativeGroupCommitOutcome.Unavailable
        } finally {
            groupId.fill(0)
            welcome.fill(0)
            commit.fill(0)
            commitHash.fill(0)
            ratchetTree.fill(0)
        }

        val lifecycleResult = when (nativeOutcome) {
            MlsNativeGroupCommitOutcome.Rejected -> {
                expectedAcknowledgement?.let { expected ->
                    if (acknowledgements.delete(expected) != MlsWelcomeAcknowledgementMutation.Applied) {
                        return@withContext MlsAcceptedGroupCommitResult.Refused
                    }
                }
                log.w {
                    "[MLS-DIAG] native rejected ordered group Commit seq=${event.commitSeq} " +
                        "epoch=${event.epoch} code=${MlsFailureCode.MessageInvalid.value}"
                }
                return@withContext MlsAcceptedGroupCommitResult.Rejected
            }
            MlsNativeGroupCommitOutcome.Unavailable -> return@withContext MlsAcceptedGroupCommitResult.Refused
            is MlsNativeGroupCommitOutcome.Applied -> nativeOutcome.lifecycle
        }
        val joined = try {
            lifecycleResult.epoch == event.epoch &&
                lifecycleResult.kind == MlsNativeGroupLifecycle.Kind.Joined &&
                bindingMatchesSender(
                    binding = lifecycleResult.senderBinding,
                    accountId = event.senderAccountId,
                    deviceId = event.senderDeviceId,
                )
        } finally {
            lifecycleResult.clear()
        }
        if (!joined) return@withContext MlsAcceptedGroupCommitResult.Refused

        val acknowledgement = expectedAcknowledgement
        if (acknowledgement != null) {
            when (acknowledgements.markJoined(acknowledgement)) {
                MlsWelcomeAcknowledgementMutation.Applied,
                MlsWelcomeAcknowledgementMutation.AlreadyExists -> {
                    recordLeafJoin(acknowledgement)
                    val acknowledged = acknowledgeWelcome(acknowledgement.copy(joined = true))
                    replenishAfterWelcome(accountId, deviceId)
                    if (!acknowledged) return@withContext MlsAcceptedGroupCommitResult.Refused
                }
                MlsWelcomeAcknowledgementMutation.Conflict,
                MlsWelcomeAcknowledgementMutation.InvalidInput,
                MlsWelcomeAcknowledgementMutation.Unavailable -> {
                    log.w {
                        "[MLS-DIAG] joined Welcome could not be promoted for DS acknowledgement " +
                            "code=${MlsFailureCode.StorageUnavailable.value}"
                    }
                    return@withContext MlsAcceptedGroupCommitResult.Refused
                }
            }
        }
        val comparison = publishAcceptedGroupStateEcho(
            conversationId = conversationId,
            accountId = accountId,
            deviceId = deviceId,
            event = event,
        )
        if (comparison is MlsGroupStateEchoComparison.Divergent) {
            MlsAcceptedGroupCommitResult.ForkSuspected(
                epoch = comparison.epoch,
                peerDeviceCount = comparison.divergentPeerDevices.size,
            )
        } else {
            MlsAcceptedGroupCommitResult.Applied(event.epoch, joinedWelcome = expectedAcknowledgement != null)
        }
    }

    /**
     * Announces only state which native OpenMLS has already applied for this exact DS-accepted
     * event. Echo publication is best-effort: a transient DS failure must not undo a durable receive.
     */
    private suspend fun publishAcceptedGroupStateEcho(
        conversationId: String,
        accountId: String,
        deviceId: String,
        event: MlsGroupCommitEvent,
    ): MlsGroupStateEchoComparison? {
        val groupId = runCatching { groupIdBase64.decode(event.groupId) }.getOrNull() ?: return null
        val commitHash = event.commitHash.hexToBytes()?.takeIf { it.size == 32 } ?: run {
            groupId.fill(0)
            return null
        }
        var authenticatorFingerprint: ByteArray? = null
        var serializedEcho: ByteArray? = null
        return try {
            val epochGroupId = groupId.copyOf()
            val durableEpoch = try {
                when (val current = native.currentGroupEpoch(accountId, deviceId, epochGroupId)) {
                    is MlsNativeGroupEpoch.Present -> current.value
                    MlsNativeGroupEpoch.Missing,
                    MlsNativeGroupEpoch.Unavailable,
                    -> return null
                }
            } finally {
                epochGroupId.fill(0)
            }
            if (durableEpoch != event.epoch) return null
            val authenticatorGroupId = groupId.copyOf()
            authenticatorFingerprint = try {
                native.currentEpochAuthenticatorFingerprint(accountId, deviceId, authenticatorGroupId)
                    ?.takeIf { it.size == 32 }
            } finally {
                authenticatorGroupId.fill(0)
            } ?: return null
            serializedEcho = native.signGroupStateEcho(
                accountId = accountId,
                deviceId = deviceId,
                groupId = groupId,
                acceptedEpoch = event.epoch,
                commitSequence = event.commitSeq,
                acceptedCommitHash = commitHash,
            )?.takeIf { it.isNotEmpty() && it.size <= 4096 } ?: return null
            when (
                source.publishGroupStateEcho(
                    conversationId = conversationId,
                    groupId = event.groupId,
                    deviceId = deviceId,
                    epoch = event.epoch,
                    commitSequence = event.commitSeq,
                    commitHash = event.commitHash.lowercase(),
                    serializedEcho = transportBase64.encode(serializedEcho),
                )
            ) {
                is AppResult.Success -> compareAcceptedGroupStateEcho(
                    conversationId = conversationId,
                    accountId = accountId,
                    deviceId = deviceId,
                    event = event,
                    serializedLocalEcho = serializedEcho,
                )
                is AppResult.Failure -> {
                    log.w {
                        "[MLS-DIAG] accepted group-state echo not published seq=${event.commitSeq} " +
                            "code=${MlsFailureCode.RemoteRefused.value}"
                    }
                    null
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            log.w {
                "[MLS-DIAG] accepted group-state echo preparation failed seq=${event.commitSeq} " +
                    "code=${MlsFailureCode.ProviderUnavailable.value}"
            }
            null
        } finally {
            groupId.fill(0)
            commitHash.fill(0)
            authenticatorFingerprint?.fill(0)
            serializedEcho?.fill(0)
        }
    }

    private suspend fun publishLocallyAcceptedGroupStateEcho(
        conversationId: String,
        accountId: String,
        deviceId: String,
        event: MlsGroupCommitEvent,
    ): Boolean {
        val comparison = publishAcceptedGroupStateEcho(
            conversationId = conversationId,
            accountId = accountId,
            deviceId = deviceId,
            event = event,
        )
        if (comparison is MlsGroupStateEchoComparison.Divergent) {
            log.w {
                "[MLS-DIAG] independently pinned group-state echoes diverged " +
                    "epoch=${comparison.epoch} peer_count=${comparison.divergentPeerDevices.size} " +
                    "code=${MlsFailureCode.ForkSuspected.value}"
            }
        }
        return comparison is MlsGroupStateEchoComparison.Divergent
    }

    private fun MlsGroupCommitReceipt.toEchoEvent(
        senderAccountId: String,
        senderDeviceId: String,
    ): MlsGroupCommitEvent = MlsGroupCommitEvent(
        receiptId = receiptId,
        groupId = groupId,
        epoch = epoch,
        commitSeq = commitSeq,
        claimedPriorEpoch = claimedPriorEpoch,
        supersedesSeq = supersedesSeq,
        commit = "",
        commitHash = commitHash,
        welcome = "",
        senderAccountId = senderAccountId,
        senderDeviceId = senderDeviceId,
        acceptedAt = acceptedAt,
    )

    private suspend fun compareAcceptedGroupStateEcho(
        conversationId: String,
        accountId: String,
        deviceId: String,
        event: MlsGroupCommitEvent,
        serializedLocalEcho: ByteArray,
    ): MlsGroupStateEchoComparison? {
        val directory = when (val result = source.loadConversationDevices(conversationId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return null
        }
        val localEntry = directory
            .filter { it.accountId == accountId && it.deviceId == deviceId && it.lifecycle == DeviceLifecycle.Active }
            .singleOrNull() ?: return null
        val localRecord = DeviceKeyRecord(
            accountId = accountId,
            deviceId = deviceId,
            keyVersion = localEntry.keyVersion,
            signingKeyFingerprint = localEntry.signingKeyFingerprint,
        )
        keyHistory.observe(localRecord)
        val localCheckpoint = keyHistory.checkpointFor(accountId, deviceId) ?: return null
        if (
            localCheckpoint.keyVersion != localEntry.keyVersion ||
            localCheckpoint.signingKeyFingerprint != localEntry.signingKeyFingerprint
        ) return null

        val localCandidate = MlsGroupStateEchoCodec.decode(serializedLocalEcho) ?: return null
        val localEcho = try {
            if (
                localCandidate.accountId != accountId || localCandidate.deviceId != deviceId ||
                localCandidate.groupIdBase64 != event.groupId || localCandidate.epoch != event.epoch ||
                localCandidate.commitSequence != event.commitSeq ||
                !localCandidate.commitHashHex.equals(event.commitHash, ignoreCase = true)
            ) {
                null
            } else {
                MlsAuthenticatedGroupStateEcho.authenticate(
                    candidate = localCandidate,
                    trustedSigningKeyFingerprint = localEntry.signingKeyFingerprint,
                    verifier = native.groupStateEchoSignatureVerifier(),
                )
            }
        } finally {
            localCandidate.serializedEcho.fill(0)
        } ?: return null

        val peerRows = when (val result = source.loadGroupStateEchoes(conversationId, event.groupId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return null
        }
        val peerEvidence = MlsGroupStateEchoPeerAuthenticator.authenticate(
            localAccountId = accountId,
            localDeviceId = deviceId,
            groupIdBase64 = event.groupId,
            rows = peerRows,
            directory = directory,
            keyHistory = keyHistory,
            verifier = native.groupStateEchoSignatureVerifier(),
        )
        val comparison = MlsGroupStateEchoComparator.compare(localEcho, peerEvidence.authenticatedPeers)
            .withEvidenceCompleteness(
                missingPeerDevices = peerEvidence.missingPeerDevices,
                rejectedPeerDevices = peerEvidence.rejectedPeerDevices,
            )
        // Remember before any clock/store call can throw or cancel. Every caller holds lifecycleMutex.
        if (comparison is MlsGroupStateEchoComparison.Divergent) observedForks.remember(accountId, deviceId, conversationId)
        val now = suspendRunCatching { nowMillis() }.getOrNull()?.takeIf { it >= 0L }
        when (comparison) {
            is MlsGroupStateEchoComparison.Divergent -> {
                val persisted = now?.let { detectedAt ->
                    recordForkIncidentSafely {
                        selfUpdateSchedules.recordForkIncident(
                            deviceId = deviceId, conversationId = conversationId,
                            epoch = comparison.epoch, divergentPeerCount = comparison.divergentPeerDevices.size,
                            detectedAtMillis = detectedAt,
                        )
                    }
                } == true
                if (!persisted) {
                    log.w {
                        "[MLS-DIAG] fork suspicion could not be persisted " +
                            "epoch=${comparison.epoch} code=${MlsFailureCode.ProviderUnavailable.value}"
                    }
                }
                // Durable P04-059 verdict for this same detection: the store keeps the FIRST
                // verdict (first-wins), so a repeat observation can neither rewrite it nor grow
                // the attempt reserve. Best-effort like the incident row above — a write failure
                // leaves the divergence itself unchanged and this coordinator's result untouched.
                val recordedVerdict = suspendRunCatching {
                    suspicions.record(
                        deviceId,
                        MlsForkSuspicion(
                            conversationId = conversationId,
                            epoch = comparison.epoch,
                            divergentPeerDevices = comparison.divergentPeerDevices,
                        ),
                    )
                }.getOrDefault(false)
                if (!recordedVerdict) {
                    log.w {
                        "[MLS-DIAG] fork verdict could not be persisted " +
                            "epoch=${comparison.epoch} code=${MlsFailureCode.StorageUnavailable.value}"
                    }
                }
            }
            // A later matching observation does not prove that the first divergent branch was
            // safely reconciled. Retain the warning until an authorized recovery can resolve it.
            else -> Unit
        }
        return comparison
    }

    /**
     * Folds this leaf's joined epoch into the local report (P03-046). Best-effort by design: a store
     * that cannot write leaves the join, the DS acknowledgement, and every later receive decision
     * exactly as they were, and no log line repeats the conversation id.
     */
    private suspend fun recordLeafJoin(entry: MlsWelcomeAcknowledgement) {
        if (entry.conversationId.isBlank() || entry.deviceId.isBlank()) return
        suspendRunCatching {
            leafProcessing.record(
                MlsLeafProcessingEvent.Joined(
                    deviceId = entry.deviceId,
                    conversationId = entry.conversationId,
                    epoch = entry.epoch,
                ),
            )
        }
        // The RPC does not reveal whether the consumed KeyPackage was last-resort. Scheduling an
        // immediate leaf rotation after any accepted Welcome is the conservative policy and ensures
        // last-resort joins cannot wait for the seven-day pass.
        suspendRunCatching {
            selfUpdateSchedules.requestImmediate(entry.deviceId, entry.conversationId)
        }
    }

    /** Returns the protected count of updates that have passed the exact DS receipt gate. */
    override suspend fun selfUpdateCountConversation(conversationId: String): Long? =
        withContext(ioDispatcher) {
            withLifecycleLock {
                val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
                    ?: return@withLifecycleLock null
                val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: return@withLifecycleLock null
                if (uncertainCommits.blocks(accountId, deviceId, conversationId)) return@withLifecycleLock null
                val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
                    is AppResult.Success -> result.data
                    is AppResult.Failure -> return@withLifecycleLock null
                }
                val groupId = try {
                    groupIdBase64.decode(groupIdText)
                } catch (_: IllegalArgumentException) {
                    return@withLifecycleLock null
                }
                try {
                    native.selfUpdateCount(accountId, deviceId, groupId)
                } finally {
                    groupId.fill(0)
                }
            }
        }

    override suspend fun snapshot(conversationId: String): MlsSelfUpdateProbeSnapshot? =
        (inspectSnapshot(conversationId) as? MlsSelfUpdateProbeResult.Ready)?.snapshot

    override suspend fun inspectSnapshot(conversationId: String): MlsSelfUpdateProbeResult =
        withContext(ioDispatcher) {
            withLifecycleLock {
                val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
                    ?: return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("owner_unavailable")
                val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("device_identity_unavailable")
                if (uncertainCommits.blocks(accountId, deviceId, conversationId)) {
                    return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("commit_state_unknown")
                }
                val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
                    is AppResult.Success -> result.data
                    is AppResult.Failure -> return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("group_lookup_failed")
                }
                val groupId = try {
                    groupIdBase64.decode(groupIdText)
                } catch (_: IllegalArgumentException) {
                    return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("group_id_invalid")
                }
                try {
                    val epoch = when (val state = native.currentGroupEpoch(accountId, deviceId, groupId.copyOf())) {
                        is MlsNativeGroupEpoch.Present -> state.value
                        MlsNativeGroupEpoch.Missing ->
                            return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("native_group_missing")
                        MlsNativeGroupEpoch.Unavailable ->
                            return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("native_epoch_unavailable")
                    }
                    val fingerprint = native.currentEpochAuthenticatorFingerprint(
                        accountId,
                        deviceId,
                        groupId.copyOf(),
                    ) ?: return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("authenticator_unavailable")
                    try {
                        if (fingerprint.size != 32) {
                            return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("fingerprint_invalid")
                        }
                        val acceptedCount = native.selfUpdateCount(accountId, deviceId, groupId.copyOf())
                            ?: return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("accepted_count_unavailable")
                        // The epoch and authenticator are separate UniFFI reads. Reject a raced
                        // snapshot if another operation advanced the group between those reads.
                        val confirmedEpoch = when (
                            val state = native.currentGroupEpoch(accountId, deviceId, groupId.copyOf())
                        ) {
                            is MlsNativeGroupEpoch.Present -> state.value
                            MlsNativeGroupEpoch.Missing ->
                                return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("native_group_missing")
                            MlsNativeGroupEpoch.Unavailable ->
                                return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("native_epoch_unavailable")
                        }
                        if (confirmedEpoch != epoch) {
                            return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("epoch_changed_during_read")
                        }
                        MlsSelfUpdateProbeResult.Ready(
                            MlsSelfUpdateProbeSnapshot(
                                epoch = epoch,
                                acceptedUpdateCount = acceptedCount,
                                epochAuthenticatorFingerprint = fingerprint.toLowerHex(),
                            ),
                        )
                    } finally {
                        fingerprint.fill(0)
                    }
                } finally {
                    groupId.fill(0)
                }
            }
        }

    override suspend fun performSelfUpdate(conversationId: String): MlsSelfUpdateProbeSnapshot? {
        if (!propose(conversationId, MlsProposalIntent.SelfUpdate)) return null
        return snapshot(conversationId)
    }

    override suspend fun synchronizeAndSnapshot(conversationId: String): MlsSelfUpdateProbeSnapshot? {
        if (!synchronizeAcceptedEvents(conversationId)) return null
        return snapshot(conversationId)
    }

    override suspend fun prepareConversation(conversationId: String): Boolean =
        ensureConversation(conversationId) != null

    override suspend fun rotateTestInstallationIdentity(): Boolean = withContext(ioDispatcher) {
        withLifecycleLock {
            val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
                ?: return@withLifecycleLock false
            val currentDeviceId = suspendRunCatching { identity.deviceInfo().deviceId }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return@withLifecycleLock false
            val entries = when (val result = source.loadDirectory(accountId)) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> return@withLifecycleLock false
            }
            val own = entries
                .filter { it.binding.deviceId == currentDeviceId }
                .maxByOrNull { it.version }
                ?: return@withLifecycleLock false
            when (own.lifecycle) {
                DeviceLifecycle.Active, DeviceLifecycle.PendingApproval -> {
                    if (!source.revokeDeviceAttempt(currentDeviceId, own.version).accepted) {
                        return@withLifecycleLock false
                    }
                }
                DeviceLifecycle.Revoked, DeviceLifecycle.Replaced, DeviceLifecycle.LegacyOnly -> Unit
            }
            if (
                identity.rotateInstallationIdForTest()
                    ?.let { it.isNotBlank() && it != currentDeviceId } != true
            ) return@withLifecycleLock false
            acceptedPending?.clear()
            acceptedPending = null
            log.w { "[MLS-DIAG] disposable test identity replaced; prior local MLS state is not reused" }
            true
        }
    }

    /**
     * This entry point is intentionally separate from synchronization and cadence work: only the
     * user-confirmed security action may ask it to publish a superseding Commit.
     */
    override suspend fun recoverRejectedCommitAfterUserConfirmation(
        conversationId: String,
    ): MlsRejectedCommitRecoveryResult = withContext(ioDispatcher) {
        withLifecycleLock {
            val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
                ?: return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
            val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
            if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
            if (!retryPendingAcknowledgements()) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused

            var recoveredPendingCommit = false
            val accepted = acceptedPending
            if (accepted != null) {
                if (accepted.accountId != accountId || accepted.deviceId != deviceId) {
                    accepted.clear()
                    acceptedPending = null
                    return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                }
                if (accepted.conversationId != null && accepted.conversationId != conversationId) {
                    return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                }
                if (!uncertainCommits.begin(accountId, deviceId, conversationId)) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                val flushed = native.commitGroupChecked(accepted.operationId, accepted.epoch, accepted.commitHash.copyOf())
                // Unknown or interrupted flushes must never be retried by this coordinator.
                if (flushed != MlsGroupCommitFlushResult.Unknown) {
                    uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                }
                if (flushed != MlsGroupCommitFlushResult.Applied) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                val wasRecovery = accepted.recovery
                val divergent = try {
                    accepted.conversationId?.let { acceptedConversation ->
                        publishLocallyAcceptedGroupStateEcho(
                            conversationId = acceptedConversation,
                            accountId = accountId,
                            deviceId = deviceId,
                            event = accepted.echoEvent,
                        )
                    } == true
                } finally {
                    accepted.clear()
                    acceptedPending = null
                }
                // Native already applied this Commit. Report the acceptance separately from
                // the fork finding, and do not start catch-up or a second recovery in this call.
                if (divergent) return@withLifecycleLock MlsRejectedCommitRecoveryResult.DivergentAfterApply(wasRecovery, pending = true)
                recoveredPendingCommit = wasRecovery
            }

            var rejectedCandidate: MlsGroupCommitEvent? = null
            val caughtUp = synchronizeAcceptedEventsLocked(conversationId) { rejectedCandidate = it }
            // A previously staged recovery may predate the current security request. Report its
            // acceptance separately even if catch-up now fails; never submit a second replacement here.
            if (recoveredPendingCommit) {
                return@withLifecycleLock if (caughtUp) MlsRejectedCommitRecoveryResult.RecoveredPending
                else MlsRejectedCommitRecoveryResult.PendingRecoveryUnresolved
            }
            if (caughtUp) return@withLifecycleLock MlsRejectedCommitRecoveryResult.NoRejectedCommit
            val rejected = rejectedCandidate
                ?: return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
            if (
                rejected.supersededBySeq != null || rejected.commitSeq < 1L ||
                rejected.claimedPriorEpoch < 0L || rejected.claimedPriorEpoch == Long.MAX_VALUE ||
                rejected.epoch != rejected.claimedPriorEpoch + 1L
            ) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused

            val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
            }
            val groupId = runCatching { groupIdBase64.decode(groupIdText) }.getOrNull()
                ?: return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
            try {
                val currentEpoch = when (val state = native.currentGroupEpoch(accountId, deviceId, groupId.copyOf())) {
                    is MlsNativeGroupEpoch.Present -> state.value
                    MlsNativeGroupEpoch.Missing,
                    MlsNativeGroupEpoch.Unavailable,
                    -> return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                }
                if (currentEpoch != rejected.claimedPriorEpoch) {
                    return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                }

                suspend fun rejectedRowIsCurrent(): Boolean {
                    val page = when (
                        val result = source.loadGroupCommitEventPage(
                            conversationId = conversationId,
                            afterEpoch = rejected.claimedPriorEpoch,
                            afterSequence = rejected.commitSeq - 1L,
                        )
                    ) {
                        is AppResult.Success -> result.data
                        is AppResult.Failure -> return false
                    }
                    val current = page.firstOrNull { it.commitSeq == rejected.commitSeq } ?: return false
                    return current.receiptId == rejected.receiptId &&
                        current.groupId == rejected.groupId &&
                        current.epoch == rejected.epoch &&
                        current.claimedPriorEpoch == rejected.claimedPriorEpoch &&
                        current.supersededBySeq == null &&
                        current.commitHash.equals(rejected.commitHash, ignoreCase = true)
                }

                if (!rejectedRowIsCurrent()) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                val prepared = native.selfUpdateGroup(accountId, deviceId, groupId.copyOf())
                    ?: return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                try {
                    if (
                        prepared.kind != MlsNativeGroupLifecycle.Kind.SelfUpdated ||
                        prepared.epoch != currentEpoch + 1L ||
                        prepared.operationId.isBlank() ||
                        prepared.commit.isEmpty() ||
                        prepared.commitHash.size != 32 ||
                        prepared.welcomes.isNotEmpty() ||
                        prepared.selectedKeyPackages.isNotEmpty()
                    ) {
                        native.discardGroup(prepared.operationId)
                        return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                    }
                    if (!rejectedRowIsCurrent()) {
                        native.discardGroup(prepared.operationId)
                        return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                    }

                    val localHash = prepared.commitHash.copyOf()
                    if (!uncertainCommits.begin(accountId, deviceId, conversationId)) {
                        native.discardGroup(prepared.operationId) // no request was sent
                        localHash.fill(0)
                        return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                    }
                    val receipt = try {
                        when (val result = source.acceptGroupCommit(
                            conversationId = conversationId,
                            groupId = groupIdText,
                            epoch = prepared.epoch,
                            commit = transportBase64.encode(prepared.commit),
                            commitHash = localHash.toLowerHex(),
                            welcome = "",
                            senderDeviceId = deviceId,
                            keyPackages = emptyList(),
                            claimedPriorEpoch = currentEpoch,
                            supersedesSeq = rejected.commitSeq,
                        )) {
                            is AppResult.Success -> result.data
                            is AppResult.Failure -> {
                                // A transport error cannot establish that the DS rejected this candidate.
                                localHash.fill(0)
                                return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                            }
                        }
                    } catch (failure: Throwable) {
                        localHash.fill(0)
                        throw failure
                    }
                    val receiptMatches = receipt.receiptId.isNotBlank() && receipt.groupId == groupIdText &&
                        receipt.epoch == prepared.epoch &&
                        receipt.claimedPriorEpoch == currentEpoch &&
                        receipt.commitSeq > rejected.commitSeq &&
                        receipt.supersedesSeq == rejected.commitSeq &&
                        receipt.acceptedAt.isNotBlank() &&
                        receipt.commitHash.equals(localHash.toLowerHex(), ignoreCase = true)
                    if (!receiptMatches) {
                        // A mismatched receipt cannot exclude server acceptance; retain staging and quarantine.
                        localHash.fill(0)
                        return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                    }
                    val committed = try {
                        native.commitGroupChecked(prepared.operationId, receipt.epoch, localHash.copyOf())
                    } catch (failure: Throwable) {
                        localHash.fill(0)
                        throw failure
                    }
                    if (committed != MlsGroupCommitFlushResult.Applied) {
                        acceptedPending = AcceptedPending(
                            accountId,
                            deviceId,
                            prepared.operationId,
                            prepared.epoch,
                            localHash.copyOf(),
                            echoEvent = receipt.toEchoEvent(accountId, deviceId),
                            conversationId = conversationId,
                            recovery = true,
                        )
                        if (committed == MlsGroupCommitFlushResult.NotStarted) {
                            uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                        }
                        localHash.fill(0)
                        return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused
                    }
                    uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                    val divergent = try {
                        publishLocallyAcceptedGroupStateEcho(
                            conversationId = conversationId,
                            accountId = accountId,
                            deviceId = deviceId,
                            event = receipt.toEchoEvent(accountId, deviceId),
                        )
                    } finally {
                        localHash.fill(0)
                    }
                    if (divergent) MlsRejectedCommitRecoveryResult.DivergentAfterApply(recoveryCommitApplied = true)
                    else MlsRejectedCommitRecoveryResult.Recovered
                } finally {
                    prepared.clear()
                }
            } finally {
                groupId.fill(0)
            }
        }
    }

    override suspend fun propose(conversationId: String, intent: MlsProposalIntent): Boolean {
        if (intent != MlsProposalIntent.SelfUpdate) return false
        return proposeSelfUpdate(conversationId) == MlsSelfUpdateProposalResult.Applied
    }

    override suspend fun proposeSelfUpdate(conversationId: String): MlsSelfUpdateProposalResult = withContext(ioDispatcher) {
        withLifecycleLock {
            val accountId = owner.userId.value?.takeIf { it.isNotBlank() }
                ?: return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
            val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
            if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
            if (!retryPendingAcknowledgements()) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
            val accepted = acceptedPending
            if (accepted != null) {
                if (accepted.accountId != accountId || accepted.deviceId != deviceId) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                if (accepted.conversationId != null && accepted.conversationId != conversationId) {
                    return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                }
                if (!uncertainCommits.begin(accountId, deviceId, conversationId)) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                val flushed = native.commitGroupChecked(accepted.operationId, accepted.epoch, accepted.commitHash.copyOf())
                // Unknown or interrupted flushes must never be retried by this coordinator.
                if (flushed != MlsGroupCommitFlushResult.Unknown) {
                    uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                }
                if (flushed != MlsGroupCommitFlushResult.Applied) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                val divergent = try {
                    accepted.conversationId?.let { acceptedConversation ->
                        publishLocallyAcceptedGroupStateEcho(
                            conversationId = acceptedConversation,
                            accountId = accountId,
                            deviceId = deviceId,
                            event = accepted.echoEvent,
                        )
                    } == true
                } finally {
                    accepted.clear()
                    acceptedPending = null
                }
                // The pending Commit was already applied, but this invocation has not submitted
                // a new self-update. Do not advance membership after a detected divergence.
                if (divergent) return@withLifecycleLock MlsSelfUpdateProposalResult.DivergentAfterApply(
                    selfUpdateApplied = accepted.selfUpdate || accepted.recovery,
                    pending = true,
                )
            }
            if (!synchronizeAcceptedEventsLocked(conversationId)) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
            val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
            }
            val groupId = try {
                groupIdBase64.decode(groupIdText)
            } catch (_: IllegalArgumentException) {
                return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
            }
            try {
                val current = native.ensureGroup(accountId, deviceId, groupId, emptyList())
                    ?: return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                val priorEpoch = try {
                    if (current.kind == MlsNativeGroupLifecycle.Kind.Joined || current.epoch < 1) {
                        return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                    }
                    current.epoch
                } finally {
                    current.clear()
                }
                val prepared = native.selfUpdateGroup(accountId, deviceId, groupId)
                    ?: return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                try {
                    if (
                        prepared.kind != MlsNativeGroupLifecycle.Kind.SelfUpdated ||
                        prepared.epoch != priorEpoch + 1 ||
                        prepared.operationId.isBlank() ||
                        prepared.commit.isEmpty() ||
                        prepared.commitHash.size != 32 ||
                        prepared.welcomes.isNotEmpty() ||
                        prepared.selectedKeyPackages.isNotEmpty()
                    ) {
                        native.discardGroup(prepared.operationId)
                        return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                    }
                    val localHash = prepared.commitHash.copyOf()
                    if (!uncertainCommits.begin(accountId, deviceId, conversationId)) {
                        native.discardGroup(prepared.operationId) // no request was sent
                        localHash.fill(0)
                        return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                    }
                    val receipt = try {
                        when (val result = source.acceptGroupCommit(
                            conversationId = conversationId,
                            groupId = groupIdText,
                            epoch = prepared.epoch,
                            commit = transportBase64.encode(prepared.commit),
                            commitHash = localHash.toLowerHex(),
                            welcome = "",
                            senderDeviceId = deviceId,
                            keyPackages = emptyList(),
                            claimedPriorEpoch = priorEpoch,
                        )
                    ) {
                        is AppResult.Success -> result.data
                        is AppResult.Failure -> {
                            // The server may have committed before the response was lost. Keep staging and quarantine.
                            localHash.fill(0)
                            return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                        }
                        }
                    } catch (failure: Throwable) {
                        localHash.fill(0)
                        throw failure
                    }
                    if (
                        receipt.receiptId.isBlank() ||
                        receipt.groupId != groupIdText ||
                        receipt.epoch != prepared.epoch ||
                        receipt.claimedPriorEpoch != priorEpoch ||
                        receipt.commitSeq < 1 ||
                        receipt.supersedesSeq != null ||
                        receipt.acceptedAt.isBlank() ||
                        !receipt.commitHash.equals(localHash.toLowerHex(), ignoreCase = true)
                    ) {
                        // A mismatched receipt is also an unknown outcome; do not discard the candidate.
                        localHash.fill(0)
                        return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                    }
                    val committed = try {
                        native.commitGroupChecked(prepared.operationId, receipt.epoch, localHash.copyOf())
                    } catch (failure: Throwable) {
                        localHash.fill(0)
                        throw failure
                    }
                    if (committed != MlsGroupCommitFlushResult.Applied) {
                        acceptedPending = AcceptedPending(
                            accountId,
                            deviceId,
                            prepared.operationId,
                            prepared.epoch,
                            localHash,
                            echoEvent = receipt.toEchoEvent(accountId, deviceId),
                            conversationId = conversationId,
                            selfUpdate = true,
                        )
                        if (committed == MlsGroupCommitFlushResult.NotStarted) {
                            uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                        }
                        return@withLifecycleLock MlsSelfUpdateProposalResult.Refused
                    }
                    uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)
                    val divergent = try {
                        publishLocallyAcceptedGroupStateEcho(
                            conversationId = conversationId,
                            accountId = accountId,
                            deviceId = deviceId,
                            event = receipt.toEchoEvent(accountId, deviceId),
                        )
                    } finally {
                        localHash.fill(0)
                    }
                    if (divergent) MlsSelfUpdateProposalResult.DivergentAfterApply(selfUpdateApplied = true)
                    else MlsSelfUpdateProposalResult.Applied
                } finally {
                    prepared.clear()
                }
            } finally {
                groupId.fill(0)
            }
        }
    }

    /**
     * Replays only DS events after the durable native epoch. This is invoked before an incoming
     * application message is released, so a recipient cannot decrypt against a stale tree. Native
     * verifies each Commit signature and confirmation tag; the SQL recipient projection only lets
     * a device skip Welcome events that were intended for another installation.
     */
    override suspend fun synchronizeAcceptedEvents(conversationId: String): Boolean {
        val ownerId = owner.userId.value?.takeIf { it.isNotBlank() } ?: return false
        val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return false
        val synchronized = withContext(ioDispatcher) {
            withLifecycleLock {
                suspendRunCatching { incomingIdentityMatches(ownerId, deviceId) }.getOrNull() == true &&
                    synchronizeAcceptedEventsLocked(conversationId)
            }
        }
        if (!synchronized || !incomingPostflight(ownerId, deviceId, conversationId)) return false
        attemptImmediateSelfUpdate(conversationId, force = false)
        // An immediate update may itself have observed divergence or an uncertain Commit outcome.
        // The earlier successful catch-up cannot authorize native application receive in that case.
        return incomingPostflight(ownerId, deviceId, conversationId)
    }

    /** Attempts a persisted immediate marker only after the lifecycle lock has been released. */
    private suspend fun attemptImmediateSelfUpdate(conversationId: String, force: Boolean): Boolean {
        val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return false
        if (!force && selfUpdateSchedules.schedule(deviceId, conversationId)?.immediate != true) return false
        val outcome = proposeSelfUpdate(conversationId)
        if (outcome.selfUpdateApplied) {
            suspendRunCatching {
                selfUpdateSchedules.recordSelfUpdateOutcome(
                    outcome, deviceId, conversationId, nowMillis().coerceAtLeast(0L),
                )
            }
        }
        return outcome == MlsSelfUpdateProposalResult.Applied
    }

    private suspend fun synchronizeAcceptedEventsLocked(
        conversationId: String,
        onRejectedCandidate: (MlsGroupCommitEvent?) -> Unit = {},
    ): Boolean {
        val accountId = owner.userId.value?.takeIf { it.isNotBlank() } ?: return false
        val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return false
        if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return false
        val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return false
        }
        if (!retryPendingAcknowledgements()) return false
        val pending = when (val result = acknowledgements.pending()) {
            MlsWelcomeAcknowledgementPending.Unavailable -> return false
            is MlsWelcomeAcknowledgementPending.Available -> result.entries
        }
        val stagedForConversation = pending.filter {
            !it.joined && it.conversationId == conversationId
        }
        if (stagedForConversation.isNotEmpty()) {
            for (staged in stagedForConversation) {
                // A staged Welcome receipt may be several sequence positions behind the page boundary
                // because earlier same-epoch candidates were rejected. Walk bounded pages until the
                // exact receipt is found; the sequence cursor is never treated as MLS state.
                var afterSequence = 0L
                var event: MlsGroupCommitEvent? = null
                while (event == null) {
                    val page = when (
                        val result = source.loadGroupCommitEventPage(
                            conversationId = conversationId,
                            afterEpoch = staged.epoch - 1,
                            afterSequence = afterSequence,
                        )
                    ) {
                        is AppResult.Success -> result.data
                        is AppResult.Failure -> return false
                    }
                    if (page.isEmpty()) return false
                    var lastSequence = afterSequence
                    for (candidate in page) {
                        if (candidate.commitSeq <= lastSequence) return false
                        lastSequence = candidate.commitSeq
                        if (candidate.receiptId == staged.receiptId) {
                            event = candidate
                            break
                        }
                    }
                    if (event == null) {
                        if (lastSequence <= afterSequence) return false
                        afterSequence = lastSequence
                    }
                }
                if (event.supersededBySeq != null) {
                    // This receipt was staged before the superseding row appeared. It was not
                    // joined, so discard its local pending record and let the normal ordered catch-up
                    // consider the surviving candidate instead of retrying this stale Welcome forever.
                    if (acknowledgements.delete(staged) != MlsWelcomeAcknowledgementMutation.Applied) {
                        return false
                    }
                    continue
                }
                when (val result = joinAcceptedEventInternal(conversationId, event, ByteArray(0))) {
                    is MlsAcceptedGroupCommitResult.Applied -> Unit
                    is MlsAcceptedGroupCommitResult.ForkSuspected -> {
                        log.w {
                            "[MLS-DIAG] independently pinned group-state echoes diverged " +
                                "epoch=${result.epoch} peer_count=${result.peerDeviceCount} " +
                                "code=${MlsFailureCode.ForkSuspected.value}"
                        }
                        return false
                    }
                    MlsAcceptedGroupCommitResult.Skipped,
                    MlsAcceptedGroupCommitResult.Rejected,
                    MlsAcceptedGroupCommitResult.Refused,
                    -> return false
                }
            }
        }

        val groupId = runCatching { groupIdBase64.decode(groupIdText) }.getOrNull()
            ?: return false
        if (groupId.isEmpty() || groupId.size > 255) {
            groupId.fill(0)
            return false
        }
        val epochGroupId = groupId.copyOf()
        var localEpoch: Long? = try {
            when (val epoch = native.currentGroupEpoch(accountId, deviceId, epochGroupId)) {
                is MlsNativeGroupEpoch.Present -> epoch.value.takeIf { it >= 0 } ?: run {
                    groupId.fill(0)
                    return false
                }
                MlsNativeGroupEpoch.Missing -> null
                MlsNativeGroupEpoch.Unavailable -> {
                    groupId.fill(0)
                    return false
                }
            }
        } finally {
            epochGroupId.fill(0)
            groupId.fill(0)
        }

        // The catch-up cursor is independent from the durable MLS epoch. A rejected event advances
        // only this in-call DS sequence cursor so a later candidate from the same local epoch can be
        // examined; it never changes native state or becomes a persistent skip. If no later candidate
        // verifies, catch-up remains failed and the same rejected event is surfaced again next time.
        var afterSequence = 0L
        var hasUnresolvedRejectedCandidate = false
        var lastRejectedCandidate: MlsGroupCommitEvent? = null
        while (true) {
            val page = when (
                val result = source.loadGroupCommitEventPage(
                    conversationId = conversationId,
                    afterEpoch = localEpoch ?: 0L,
                    afterSequence = afterSequence,
                )
            ) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> return false
            }
            if (page.isEmpty()) {
                if (hasUnresolvedRejectedCandidate) {
                    onRejectedCandidate(lastRejectedCandidate)
                    log.w {
                        "[MLS-DIAG] no verified replacement followed a rejected group Commit " +
                            "code=${MlsFailureCode.GroupCommitCatchUpStalled.value}"
                    }
                }
                return !hasUnresolvedRejectedCandidate
            }

            var lastSequence = afterSequence
            for (event in page) {
                if (event.commitSeq <= lastSequence) {
                    log.w {
                        "[MLS-DIAG] group commit sequence did not advance " +
                            "code=${MlsFailureCode.GroupCommitCatchUpStalled.value}"
                    }
                    return false
                }
                lastSequence = event.commitSeq

                // A page is selected at the epoch held when the request began. If an earlier event
                // in that same page was applied, later candidates claiming its old prior epoch lose
                // without another native merge attempt. Advancing this DS cursor does not advance MLS.
                if (localEpoch != null && event.claimedPriorEpoch < localEpoch) {
                    afterSequence = event.commitSeq
                    continue
                }

                when (val result = joinAcceptedEventInternal(conversationId, event, ByteArray(0))) {
                    is MlsAcceptedGroupCommitResult.Applied -> {
                        if (result.epoch != event.epoch) return false
                        localEpoch = result.epoch
                        afterSequence = event.commitSeq
                        hasUnresolvedRejectedCandidate = false
                        lastRejectedCandidate = null
                    }
                    MlsAcceptedGroupCommitResult.Skipped -> {
                        afterSequence = event.commitSeq
                    }
                    MlsAcceptedGroupCommitResult.Rejected -> {
                        // OpenMLS refused the candidate without flushing group state. Keep the local
                        // epoch unchanged while seeking another ordered candidate in this same epoch.
                        afterSequence = event.commitSeq
                        hasUnresolvedRejectedCandidate = true
                        lastRejectedCandidate = event
                        log.w {
                            "[MLS-DIAG] rejected Commit remains unapplied at local epoch=${localEpoch ?: 0L} " +
                                "seq=${event.commitSeq}"
                        }
                    }
                    MlsAcceptedGroupCommitResult.Refused -> return false
                    is MlsAcceptedGroupCommitResult.ForkSuspected -> {
                        log.w {
                            "[MLS-DIAG] independently pinned group-state echoes diverged " +
                                "epoch=${result.epoch} peer_count=${result.peerDeviceCount} " +
                                "code=${MlsFailureCode.ForkSuspected.value}"
                        }
                        return false
                    }
                }
            }
            if (afterSequence != page.last().commitSeq || lastSequence != page.last().commitSeq) {
                log.w {
                    "[MLS-DIAG] group commit page cursor stalled " +
                        "code=${MlsFailureCode.GroupCommitCatchUpStalled.value}"
                }
                return false
            }
        }
    }

    /**
     * Tops up this installation's own mailbox while it is below ADR 0078 §1's low-stock threshold.
     *
     * Two asymmetries are deliberate. Replacing the package a Welcome just consumed is load-bearing and
     * still blocks that Welcome (see the `localEpoch == null` guard); a routine top-up never blocks,
     * because the peer that would consume the missing package is not part of this send. And the count is
     * optimistic only to bound the loop: publication is deduped server-side by the
     * `(user_id, device_id, key_version, key_package)` unique index, so a native layer that handed back
     * the same package twice would appear to succeed while stock never grew — which is why the mailbox,
     * not the local counter, is logged as the result.
     */
    private suspend fun replenishOwnKeyPackagesLocked(
        accountId: String,
        deviceId: String,
        conversationId: String,
        packageRows: List<MlsKeyPackageEntry>,
    ) {
        val known = packageRows.count { it.deviceId == deviceId }
        if (known >= MlsKeyPackageLowStockThreshold) return
        val topUp = topUpOwnKeyPackagesLocked(accountId, deviceId, known)
        if (topUp.published == 0) {
            // Before this split both causes logged `provider_unavailable`: a device awaiting approval and a
            // network that had not come back yet were indistinguishable from the log alone.
            log.w {
                "[MLS-DIAG] KeyPackage mailbox low and replenishment unavailable stock=$known " +
                    "code=${topUp.refusalCode.value} retryable=${!topUp.permanent}"
            }
            return
        }
        val published = topUp.published
        val verified = when (val result = source.loadKeyPackages(conversationId)) {
            is AppResult.Success -> result.data.count { it.deviceId == deviceId }.toString()
            is AppResult.Failure -> "unavailable"
        }
        log.i {
            "[MLS-DIAG] KeyPackage replenishment stock=$known published=$published verified=$verified " +
                "target=$MlsKeyPackageStockTarget"
        }
    }

    /**
     * The publish loop, shared by both of ADR 0078 §1's replenishment triggers. Returns the number of
     * publications that were accepted; a refusal ends the pass rather than retrying inside it, because the
     * only refusals worth having (lifetime, quota) are the server's and repeating them adds load.
     */
    private suspend fun topUpOwnKeyPackagesLocked(accountId: String, deviceId: String, known: Int): MlsKeyPackageTopUp {
        var published = 0
        var refusal: MlsRpcAttempt? = null
        while (published < MlsKeyPackageReplenishRoundsPerPass && known + published < MlsKeyPackageStockTarget) {
            val attempt = ensureLocalKeyPackage(accountId, deviceId)
            if (attempt !is MlsRpcAttempt.Accepted) {
                refusal = attempt
                break
            }
            published++
        }
        return MlsKeyPackageTopUp(published = published, refusal = refusal)
    }

    /**
     * ADR 0078 §1's foreground trigger, driven by the existing foreground collector in
     * `MlsPastEpochSecretCleanupCoordinator`. Unlike the send path there is no conversation whose mailbox
     * can be counted for free here, so this is the consumer of the device-scoped count RPC — one
     * round-trip per resume is exactly why that RPC exists instead of reusing `get_mls_key_packages`.
     * Runs under the lifecycle lock: a resume racing an outgoing send must not interleave two
     * provisioning passes for the same device.
     */
    suspend fun replenishKeyPackagesOnForeground(): Unit = withContext(ioDispatcher) {
        val accountId = owner.userId.value?.takeIf { it.isNotBlank() } ?: return@withContext
        val deviceId = suspendRunCatching { identity.deviceInfo().deviceId }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return@withContext
        withLifecycleLock {
            val known = when (val result = source.loadKeyPackageStock(deviceId)) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> {
                    log.w {
                        "[MLS-DIAG] KeyPackage stock unreadable, foreground top-up skipped " +
                            "code=${MlsFailureCode.RemoteRefused.value}"
                    }
                    return@withLifecycleLock
                }
            }
            if (known >= MlsKeyPackageLowStockThreshold) return@withLifecycleLock
            val topUp = topUpOwnKeyPackagesLocked(accountId, deviceId, known)
            // A permanent refusal repeats on every resume, so it is the one case worth naming: 25 publishes
            // per foreground over a mailbox that will never accept one is wasted traffic and a false sense of
            // recovery. Retryable stays at info — the next resume is a genuine second chance.
            if (topUp.permanent) {
                log.w {
                    "[MLS-DIAG] KeyPackage foreground top-up refused stock=$known published=${topUp.published} " +
                        "code=${topUp.refusalCode.value} retryable=false"
                }
            } else {
                log.i {
                    "[MLS-DIAG] KeyPackage foreground top-up stock=$known published=${topUp.published} " +
                        "target=$MlsKeyPackageStockTarget"
                }
            }
        }
    }

    /**
     * ADR 0078 §1's second trigger: a processed Welcome consumed one of this device's packages, and the
     * single replacement above only keeps the device joinable, not stocked. Best-effort on purpose — the
     * join and its acknowledgement are already durable, so a refused or unreachable top-up must never turn
     * a completed Welcome into a failure; the next resume, send, or Welcome retries it.
     */
    private suspend fun replenishAfterWelcome(accountId: String, deviceId: String) {
        val known = when (val result = source.loadKeyPackageStock(deviceId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return
        }
        if (known >= MlsKeyPackageLowStockThreshold) return
        topUpOwnKeyPackagesLocked(accountId, deviceId, known)
    }

    /**
     * Provision and publish exactly one package for this installation.
     *
     * Every early return used to be the same `false`, which is why a mailbox that could not be filled was
     * indistinguishable from one that must not be filled. A refusal that reads the directory or asks for a
     * challenge is transport uncertainty and stays retryable; a refusal about this device's own credential —
     * no active row, a fingerprint that disagrees with the directory — is permanent and says so.
     */
    private suspend fun ensureLocalKeyPackage(accountId: String, deviceId: String): MlsRpcAttempt {
        val entries = when (val result = source.loadDirectory(accountId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure ->
                return MlsRpcAttempt.BlockedLocally(MlsFailureCode.RemoteRefused, retryable = true)
        }
        val own = entries
            .filter { it.binding.deviceId == deviceId }
            .maxByOrNull { it.version }
            ?.takeIf { it.lifecycle == DeviceLifecycle.Active }
            ?: return MlsRpcAttempt.BlockedLocally(MlsFailureCode.CredentialUnavailable, retryable = false)
        val challenge = when (val result = source.requestChallenge(deviceId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure ->
                return MlsRpcAttempt.BlockedLocally(MlsFailureCode.RemoteRefused, retryable = true)
        }
        val material = try {
            native.provisionDevice(accountId, deviceId, own.version.toLong(), challenge)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return MlsRpcAttempt.BlockedLocally(MlsFailureCode.ProviderUnavailable, retryable = false)
        return try {
            val fingerprint = material.fingerprint.decodeToString().takeIf { it.isNotBlank() }
                ?: return MlsRpcAttempt.BlockedLocally(MlsFailureCode.InvalidInput, retryable = false)
            if (own.binding.signingKeyFingerprint != fingerprint) {
                return MlsRpcAttempt.BlockedLocally(MlsFailureCode.BindingContractMismatch, retryable = false)
            }
            source.publishKeyPackageAttempt(
                deviceId = deviceId,
                keyVersion = own.version,
                ciphersuite = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
                keyPackage = transportBase64.encode(material.keyPackage),
            )
        } finally {
            material.clear()
        }
    }

    /** Compare identity again because catch-up and the immediate update release the lifecycle lock. */
    private fun incomingIdentityMatches(accountId: String, deviceId: String): Boolean =
        owner.userId.value == accountId && identity.deviceInfo().deviceId == deviceId

    /**
     * Recheck after work that may have observed divergence or uncertain submission. This is still
     * only a same-instance preflight: native application receive happens after this lock is released.
     */
    private suspend fun incomingPostflight(accountId: String, deviceId: String, conversationId: String): Boolean =
        withContext(ioDispatcher) {
            withLifecycleLock {
                val sameIdentity = suspendRunCatching { incomingIdentityMatches(accountId, deviceId) }.getOrNull() == true
                sameIdentity && forkVerdictIsClear(accountId, deviceId, conversationId)
            }
        }

    /** Narrow just-before-submit preflight; it cannot serialize a later verdict write with an RPC. */
    override suspend fun maySubmitPreparedMessage(
        conversationId: String,
        accountId: String,
        deviceId: String,
    ): Boolean = withContext(ioDispatcher) {
        withLifecycleLock {
            if (accountId.isBlank() || deviceId.isBlank() || conversationId.isBlank()) return@withLifecycleLock false
            if (owner.userId.value != accountId) return@withLifecycleLock false
            val currentDevice = suspendRunCatching { identity.deviceInfo().deviceId }.getOrNull()
            if (currentDevice != deviceId) return@withLifecycleLock false
            forkVerdictIsClear(accountId, deviceId, conversationId)
        }
    }

    /** Caller holds lifecycleMutex. None is not proof of consistency or of a past successful write. */
    private suspend fun forkVerdictIsClear(accountId: String, deviceId: String, conversationId: String): Boolean {
        if (observedForks.blocks(accountId, deviceId, conversationId) || uncertainCommits.blocks(accountId, deviceId, conversationId)) return false
        if (suspendRunCatching { suspicions.read(deviceId, conversationId) }.getOrNull() != MlsForkSuspicionRead.None) return false
        // A persisted warning can survive a failed separate verdict write and coordinator recreation.
        // An unreadable/missing incident list is NOT evidence that no earlier divergence occurred.
        val incidents = suspendRunCatching { selfUpdateSchedules.forkIncidents(deviceId) }.getOrNull()
        return incidents?.none { it.conversationId == conversationId } != false
    }

    private suspend fun retryPendingAcknowledgements(): Boolean {
        return when (val pending = acknowledgements.pending()) {
            MlsWelcomeAcknowledgementPending.Unavailable -> {
                log.w { "[MLS-DIAG] durable Welcome acknowledgement queue unavailable code=${MlsFailureCode.StorageUnavailable.value}" }
                false
            }
            is MlsWelcomeAcknowledgementPending.Available -> {
                var allAcknowledged = true
                pending.entries
                    .filter { it.joined }
                    .forEach { entry ->
                        if (!acknowledgeWelcome(entry)) allAcknowledged = false
                    }
                allAcknowledged
            }
        }
    }

    private suspend fun acknowledgeWelcome(entry: MlsWelcomeAcknowledgement): Boolean {
        return when (
            val result = source.acknowledgeGroupCommit(
                receiptId = entry.receiptId,
                groupId = entry.groupId,
                epoch = entry.epoch,
                commitHash = entry.commitHash.lowercase(),
                deviceId = entry.deviceId,
            )
        ) {
            is AppResult.Success -> {
                when (acknowledgements.delete(entry)) {
                    MlsWelcomeAcknowledgementMutation.Applied,
                    MlsWelcomeAcknowledgementMutation.AlreadyExists -> Unit
                    else -> log.w { "[MLS-DIAG] server ack succeeded; local ack cleanup will retry code=${MlsFailureCode.StorageUnavailable.value}" }
                }
                true
            }
            is AppResult.Failure -> {
                log.w { "[MLS-DIAG] DS Welcome acknowledgement remains pending code=${MlsFailureCode.RemoteRefused.value}" }
                false
            }
        }
    }
}

internal sealed interface MlsRejectedCommitRecoveryResult {
    /** The exact replacement receipt was validated and its native state was committed locally. */
    data object Recovered : MlsRejectedCommitRecoveryResult

    /** A previously accepted replacement was flushed and catch-up finished in this call. */
    data object RecoveredPending : MlsRejectedCommitRecoveryResult

    /** The previous replacement was flushed, but catch-up did not finish; do not report recovery success. */
    data object PendingRecoveryUnresolved : MlsRejectedCommitRecoveryResult

    /**
     * A flushed pending or fresh Commit had divergent authenticated echo evidence. The Commit
     * remains applied; [recoveryCommitApplied] says whether it was a recovery replacement.
     * This is not a durable guarantee that the best-effort suspicion write succeeded.
     */
    data class DivergentAfterApply(val recoveryCommitApplied: Boolean, val pending: Boolean = false) : MlsRejectedCommitRecoveryResult

    /** Catch-up completed without a locally rejected, still-unresolved commit. */
    data object NoRejectedCommit : MlsRejectedCommitRecoveryResult

    /** The state was unavailable or any verification/acceptance step refused; no success is claimed. */
    data object Refused : MlsRejectedCommitRecoveryResult
}

/** A fork result is unresolved even if a self-update Commit was already applied. */
internal sealed interface MlsSelfUpdateProposalResult {
    val selfUpdateApplied: Boolean
    data object Refused : MlsSelfUpdateProposalResult { override val selfUpdateApplied = false }
    data object Applied : MlsSelfUpdateProposalResult { override val selfUpdateApplied = true }
    data class DivergentAfterApply(override val selfUpdateApplied: Boolean, val pending: Boolean = false) : MlsSelfUpdateProposalResult
}

internal interface MlsOutgoingLifecycle {
    /**
     * Ensures native state for the conversation and returns the exact server-issued opaque GroupId
     * together with the committed leaf-set checkpoint used to authorize preparation.
     */
    suspend fun ensureConversation(conversationId: String): MlsOutgoingConversation?

    /** Dispatches a typed proposal intent through the production native/DS lifecycle path. */
    suspend fun propose(conversationId: String, intent: MlsProposalIntent): Boolean = false

    /** Preserves whether a divergent result already applied a self-update, for cadence accounting. */
    suspend fun proposeSelfUpdate(conversationId: String): MlsSelfUpdateProposalResult =
        if (propose(conversationId, MlsProposalIntent.SelfUpdate)) MlsSelfUpdateProposalResult.Applied
        else MlsSelfUpdateProposalResult.Refused

    /** Performs an explicitly scheduled leaf self-update through the typed intent caller. */
    suspend fun selfUpdateConversation(conversationId: String): Boolean =
        propose(conversationId, MlsProposalIntent.SelfUpdate)

    /** Returns the protected count of self-updates that have an exact accepted DS receipt. */
    suspend fun selfUpdateCountConversation(conversationId: String): Long? = null

    /**
     * User-confirmed recovery only: inspect catch-up, and publish a same-prior self-update only when
     * OpenMLS has locally rejected an exact ordered candidate that remains unsuperseded.
     */
    suspend fun recoverRejectedCommitAfterUserConfirmation(
        conversationId: String,
    ): MlsRejectedCommitRecoveryResult = MlsRejectedCommitRecoveryResult.Refused

    /**
     * Rechecks a prepared envelope immediately before transport. Implementations must fail closed
     * when verdict state is unreadable. A successful read is not an atomic fence with the RPC.
     */
    suspend fun maySubmitPreparedMessage(conversationId: String, accountId: String, deviceId: String): Boolean = false

    /** Rechecks the checkpoint after native preparation and before the atomic state/outbox write. */
    suspend fun validateCommittedLeafSet(
        conversationId: String,
        groupId: ByteArray,
        checkpoint: MlsCommittedLeafSetCheckpoint,
        candidateEpoch: Long,
    ): Boolean = true
}

internal interface MlsIncomingLifecycle {
    suspend fun synchronizeAcceptedEvents(conversationId: String): Boolean
}

internal object UnavailableMlsOutgoingLifecycle : MlsOutgoingLifecycle {
    override suspend fun ensureConversation(conversationId: String): MlsOutgoingConversation? = null
}

internal object UnavailableMlsIncomingLifecycle : MlsIncomingLifecycle {
    override suspend fun synchronizeAcceptedEvents(conversationId: String): Boolean = false
}

/**
 * Validates the authenticated BasicCredential identity emitted by native for a Welcome sender.
 * The binding is the native `device_binding` projection: label, version, framed account/device,
 * key version, ciphersuite, and fingerprint. Only the account/device fields are compared with the
 * DS event here; the remaining fields are still structurally required so a truncated identity can
 * never be treated as a sender proof.
 */
private fun bindingMatchesSender(binding: ByteArray, accountId: String, deviceId: String): Boolean {
    val label = "metochat.device-binding".encodeToByteArray()
    val ciphersuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519".encodeToByteArray()
    var offset = 0

    fun take(count: Int): ByteArray? {
        if (count < 0 || count > binding.size - offset) return null
        return binding.copyOfRange(offset, offset + count).also { offset += count }
    }

    fun readInt(): Int? {
        val bytes = take(4) ?: return null
        return try {
            ((bytes[0].toInt() and 0xff) shl 24) or
                ((bytes[1].toInt() and 0xff) shl 16) or
                ((bytes[2].toInt() and 0xff) shl 8) or
                (bytes[3].toInt() and 0xff)
        } finally {
            bytes.fill(0)
        }
    }

    if (!binding.copyOfRangeOrNull(0, label.size).contentEquals(label)) return false
    offset = label.size
    if (readInt() != 1) return false
    val account = take(readInt() ?: return false) ?: return false
    val device = take(readInt() ?: return false) ?: run {
        account.fill(0)
        return false
    }
    val keyVersion = readInt()
    val suiteLength = readInt()
    val suite = suiteLength?.let { take(it) }
    val fingerprintLength = readInt()
    val fingerprint = fingerprintLength?.let { take(it) }
    val matches = keyVersion != null && keyVersion >= 1 &&
        suite != null && suite.contentEquals(ciphersuite) &&
        fingerprint != null && fingerprint.isNotEmpty() &&
        account.contentEquals(accountId.encodeToByteArray()) &&
        device.contentEquals(deviceId.encodeToByteArray()) &&
        offset == binding.size
    account.fill(0)
    device.fill(0)
    suite?.fill(0)
    fingerprint?.fill(0)
    return matches
}

private fun ByteArray.copyOfRangeOrNull(fromIndex: Int, toIndex: Int): ByteArray =
    if (fromIndex < 0 || toIndex < fromIndex || toIndex > size) ByteArray(0) else copyOfRange(fromIndex, toIndex)

private fun ByteArray.toLowerHex(): String = buildString(size * 2) {
    for (value in this@toLowerHex) {
        append(((value.toInt() ushr 4) and 0x0f).toString(16))
        append((value.toInt() and 0x0f).toString(16))
    }
}

private fun String.hexToBytes(): ByteArray? {
    if (length == 0 || length % 2 != 0 || length > 128) return null
    return runCatching {
        ByteArray(length / 2) { index ->
            val high = digit(this[index * 2])
            val low = digit(this[index * 2 + 1])
            ((high shl 4) or low).toByte()
        }
    }.getOrNull()
}

private fun digit(value: Char): Int = when (value) {
    in '0'..'9' -> value - '0'
    in 'a'..'f' -> value - 'a' + 10
    in 'A'..'F' -> value - 'A' + 10
    else -> error("invalid hex")
}
