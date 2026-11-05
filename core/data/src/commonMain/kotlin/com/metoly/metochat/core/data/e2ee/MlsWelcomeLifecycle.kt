@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Cold-start, foreground and reconnect work for a real native MLS installation. The recipient
 * opens and ACKs every pending Welcome; retained installations process closed-chat Commit hints
 * through the existing native-authenticated ordered feed. The original sender retries its
 * previously reserved direct-peer, bootstrap, title and Commit intents until server activation
 * and native state agree. A bounded foreground sweep also starts device-only membership changes
 * without a chat-screen action. Neither a server hint nor a retry independently verifies a signer.
 *
 * The server inbox is keyset paginated; failed native joins remain unacknowledged for the next
 * pass while other chats can progress now. A joined new target also retries activation from its
 * durable native receipt, including ACKs previously completed by an older client. A retained
 * device never fabricates an offline peer's ACK. The periodic foreground pass is a fallback for
 * missed realtime events, not a guarantee of background execution. No work runs without native.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsWelcomeLifecycle(
    private val native: MlsNativeSessionStore,
    private val receiver: MlsInitialWelcomeReceiver,
    private val activation: MlsInitialActivation,
    private val intents: MlsBootstrapIntentStore,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val network: NetworkMonitor,
    private val liveUpdates: LiveUpdatesRepository,
    private val ioDispatcher: CoroutineDispatcher,
    private val epochReceiver: MlsEpochWelcomeReceiver? = null,
    private val namedGroups: MlsNamedGroupCreation? = null,
    private val directChats: MlsConversationProvisioner? = null,
    private val pendingCommits: MlsPendingEpochCommitReceiver? = null,
    private val pendingMessages: MlsApplicationMessages? = null,
    private val packageSupply: MlsExistingDevicePackageSupply? = null,
    private val autoDevices: MlsDeviceAutoReconciler? = null,
    private val clock: Clock = Clock.System,
) {
    private data class SupplyAttempt(
        val ownerId: String, val deviceId: String, val at: Instant, val healthy: Boolean,
    )

    private val supplyLock = Mutex()
    private var lastSupplyAttempt: SupplyAttempt? = null

    /** A long-lived installation consumes one-time packages as other users add it to chats.
     * Replenish without re-enrolling its signer. Failure cannot starve other independent chat
     * joins/Commit receipts; the next foreground pass retries the SAME native package outbox. */
    private suspend fun refreshExistingPackages(ownerId: String, deviceId: String): Boolean {
        val supply = packageSupply ?: return true
        return supplyLock.withLock {
            val now = clock.now()
            val previous = lastSupplyAttempt
            if (previous != null && previous.ownerId == ownerId && previous.deviceId == deviceId &&
                now >= previous.at &&
                now - previous.at < (if (previous.healthy) 15.minutes else 1.minutes)
            ) return@withLock previous.healthy
            // An unresponsive enrollment RPC must not hold every other chat's Welcome/Commit
            // inbox indefinitely. Cancellation preserves the native exact-package outbox; it
            // will be confirmed/replayed on a later foreground pass, never regenerated here.
            val outcome = try {
                withTimeoutOrNull(PACKAGE_REFRESH_TIMEOUT_MILLIS) {
                    supply.refreshExisting(ownerId, deviceId, now)
                } ?: MlsEnrollmentOutcome.RemoteUnavailable
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                MlsEnrollmentOutcome.RemoteUnavailable
            }
            if (owner.userId.value != ownerId) {
                lastSupplyAttempt = null
                return@withLock false
            }
            val healthy = outcome is MlsEnrollmentOutcome.Available && outcome.packageCount > 0
            lastSupplyAttempt = SupplyAttempt(ownerId, deviceId, now, healthy)
            healthy
        }
    }

    private companion object {
        const val PACKAGE_REFRESH_TIMEOUT_MILLIS = 45_000L
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(owner.userId, network.isOnline, liveUpdates.isAppInForeground) { userId, online, foreground ->
                if (online && foreground) userId else null
            }.collectLatest { activeOwner ->
                // Keep the owner ID in the emission: a direct account A -> B change must cancel
                // A's in-flight RPC and restart immediately, even while both remain online.
                if (activeOwner == null) {
                    // Packages may have been claimed while backgrounded or offline. Re-entry
                    // must check immediately, not reuse an earlier healthy 15-minute result.
                    supplyLock.withLock { lastSupplyAttempt = null }
                    autoDevices?.reset()
                } else {
                    while (currentCoroutineContext().isActive) {
                        try {
                            synchronizeOnce()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // A bad local store or temporary network error must not launch an
                            // unbounded retry loop; wait for foreground/connection or this tick.
                        }
                        delay(15.seconds)
                    }
                }
            }
        }
    }

    /** One catch-up pass. Only native success advances a durable join/ACK; cursors here are local. */
    suspend fun synchronizeOnce(): Boolean {
        val userId = owner.userId.value ?: return false
        if (!network.isOnline.value) return false
        val deviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        if (deviceId.isBlank() || owner.userId.value != userId) return false
        val enrolled = try {
            native.isEnrolled(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        if (!enrolled || owner.userId.value != userId) return false

        var beforeCreatedAt: Instant? = null
        var beforeConversationId: String? = null
        var inboxHealthy = true
        do {
            val page = receiver.receiveInboxPage(deviceId, beforeCreatedAt, beforeConversationId)
            if (owner.userId.value != userId) return false
            if (page.stoppedOn == MlsInitialJoinOutcome.SessionChanged) return false
            if (page.stoppedOn != null) inboxHealthy = false
            // A full page can continue over another chat's bad Welcome, but this cursor is
            // never persisted: the failed invitation returns on the NEXT foreground tick.
            if (page.nextCreatedAt == null) break
            // A malformed server cursor must not cause an infinite acknowledgement loop.
            if (page.nextCreatedAt == beforeCreatedAt && page.nextConversationId == beforeConversationId) {
                inboxHealthy = false
                break
            }
            beforeCreatedAt = page.nextCreatedAt
            val nextId = page.nextConversationId
            if (nextId == null) {
                inboxHealthy = false
                break
            }
            beforeConversationId = nextId
        } while (currentCoroutineContext().isActive)

        // A malformed initial Welcome must not block other groups' successor Welcome or sender
        // activation. A new installation validates its KeyPackage and successor MLS tree natively.
        val epochHealthy = try {
            epochReceiver?.synchronize(userId, deviceId) ?: true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return false

        // Retained devices must merge and ACK a signed Commit even when its chat is closed.
        // The original author can confirm its own receipt; an ACKed new target can finish the
        // same pending transition without its author reopening. Neither may claim an offline
        // retained member has merged it. This pass stages no new ratchet or identity.
        val commitHealthy = try {
            pendingCommits?.synchronize(userId, deviceId) ?: true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return false
        val outboxHealthy = try {
            pendingMessages?.resumePending()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return false

        // Each named group may have reserved a native title and Room bootstrap ID before
        // preparing its Welcome. Resume ALL owner-bound intents before the general activation
        // loop; a bad chat must not leave another named group permanently without a title.
        val namedResult = try {
            namedGroups?.resumeAllPending() ?: MlsNamedGroupReplay.Complete
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsNamedGroupReplay.Incomplete
        }
        if (owner.userId.value != userId || namedResult == MlsNamedGroupReplay.SessionChanged) {
            return false
        }

        // The direct-birth RPC may have committed and lost its reply BEFORE a Room bootstrap
        // ID or native Welcome existed. Only this installation's previously reserved peer IDs
        // are retried; one unavailable peer must not strand another direct chat.
        val directResult = try {
            directChats?.resumeAllPending() ?: MlsDirectBirthReplay.Complete
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsDirectBirthReplay.Incomplete
        }
        if (owner.userId.value != userId || directResult == MlsDirectBirthReplay.SessionChanged) {
            return false
        }

        // An unreadable Room bootstrap queue cannot authorize any sender activation, but
        // must not starve independent native device-only reconciliation in other chats.
        var bootstrapHealthy = true
        val pending = try {
            intents.pending(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            bootstrapHealthy = false
            emptyList()
        }
        for (intent in pending) {
            if (owner.userId.value != userId || !network.isOnline.value) return false
            val prepared = try {
                native.loadPrepared(userId, intent.conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                bootstrapHealthy = false
                continue
            }
            if (owner.userId.value != userId) return false
            if (prepared == null) {
                bootstrapHealthy = false
                continue
            }
            // A native record from another account signals an owner-boundary failure, not
            // an ordinary bad chat that the foreground retry may ignore.
            if (prepared.ownerId != userId) return false
            if (prepared.prepared.bootstrapId != intent.bootstrapId ||
                prepared.prepared.conversationId != intent.conversationId ||
                prepared.prepared.senderDeviceId != deviceId
            ) {
                bootstrapHealthy = false
                continue
            }
            val outcome = try {
                activation.activate(intent.conversationId, deviceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                bootstrapHealthy = false
                continue
            }
            if (owner.userId.value != userId) return false
            when (outcome) {
                is MlsInitialActivationOutcome.Enabled -> {
                    val cleared = try {
                        intents.complete(userId, intent.conversationId, deviceId, intent.bootstrapId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (owner.userId.value != userId) return false
                    if (!cleared) bootstrapHealthy = false
                }
                MlsInitialActivationOutcome.RetryActivation,
                MlsInitialActivationOutcome.PublicationUnconfirmed -> Unit // Retry the SAME ID next tick.
                MlsInitialActivationOutcome.SessionChanged -> return false
                else -> bootstrapHealthy = false // No fresh Welcome/KeyPackage is prepared here.
            }
        }
        // Start at most one page of device-only changes per foreground pass. Reconciliation
        // checks the complete directory, the unchanged account set and native signed tree;
        // it cannot authorize a group-account mutation or bypass a pending Commit. The
        // existing exact-outbox retry above finishes a change after a lost acknowledgement.
        val devicesHealthy = try {
            autoDevices?.synchronizeOnce(userId) ?: true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return false
        // Existing, already-claimed Welcomes and signed Commits need no fresh public package.
        // Replenishing our future one-time packages may block for up to 45 seconds: do it AFTER
        // native join/ACK, outbox replay and retained-signer device reconciliation, never before
        // a newly enrolled recipient can open an already-published direct or group Welcome.
        val supplyHealthy = refreshExistingPackages(userId, deviceId)
        if (owner.userId.value != userId) return false
        // This pass is only completed when any reserved group title has been ACKed in native
        // sealed history. Waiting for a peer or device receipts cannot look like completion.
        return supplyHealthy && inboxHealthy && epochHealthy && commitHealthy && outboxHealthy &&
            devicesHealthy && namedResult == MlsNamedGroupReplay.Complete &&
            directResult == MlsDirectBirthReplay.Complete && bootstrapHealthy &&
            owner.userId.value == userId
    }
}
