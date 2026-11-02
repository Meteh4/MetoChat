@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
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
import kotlinx.coroutines.withContext

/**
 * Cold-start, foreground and reconnect work for a real native MLS installation. The recipient
 * independently opens and ACKs every pending Welcome; retained installations process
 * closed-chat Commit hints through the existing native-authenticated ordered feed. The original
 * sender retries only its durable bootstrap/Commit IDs until server activation and native state
 * agree. Neither a server hint nor a retry independently verifies a signer.
 *
 * The server inbox is keyset paginated; a failed native join stops on that exact envelope rather
 * than skipping to later Welcomes. The periodic foreground pass is a fallback for missed realtime
 * events, not a guarantee of background execution. No work runs without a native provider.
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
    private val pendingCommits: MlsPendingEpochCommitReceiver? = null,
    private val pendingMessages: MlsApplicationMessages? = null,
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(owner.userId, network.isOnline, liveUpdates.isAppInForeground) { userId, online, foreground ->
                userId != null && online && foreground
            }.collectLatest { active ->
                if (active) {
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

    /** One catch-up pass. Never advance an inbox cursor across a failed native join. */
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
            if (page.stoppedOn != null) {
                inboxHealthy = false // Keep this cursor; retry on the next tick.
                break
            }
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
        // Then the original author may recheck all receipts and activate the SAME native
        // Commit. This foreground pass never stages a new ratchet, identity or membership.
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

        // A named group may have reserved a Room bootstrap ID and crashed BEFORE preparing a
        // native Welcome. Resume its private intent FIRST: the general activation loop below
        // cannot activate an outbox that does not exist yet. Never invent a new group/claim ID.
        val namedResult = try {
            namedGroups?.resumePending()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        if (owner.userId.value != userId) return false

        // A bad inbound envelope must not prevent *other* conversations' sender activation.
        val pending = try {
            intents.pending(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        for (intent in pending) {
            if (owner.userId.value != userId || !network.isOnline.value) return false
            val prepared = try {
                native.loadPrepared(userId, intent.conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return false
            } ?: return false
            if (prepared.ownerId != userId || prepared.prepared.bootstrapId != intent.bootstrapId ||
                prepared.prepared.senderDeviceId != deviceId
            ) return false
            when (activation.activate(intent.conversationId, deviceId)) {
                is MlsInitialActivationOutcome.Enabled -> {
                    val cleared = try {
                        intents.complete(userId, intent.conversationId, deviceId, intent.bootstrapId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (!cleared || owner.userId.value != userId) return false
                }
                MlsInitialActivationOutcome.RetryActivation,
                MlsInitialActivationOutcome.PublicationUnconfirmed -> Unit // Retry on next tick.
                else -> return false // Conflict or missing native state: never make a new Welcome.
            }
        }
        // This pass is only completed when any reserved group title has been ACKed in native
        // sealed history. Waiting for a peer or verification must not look like a titled group.
        return inboxHealthy && epochHealthy && commitHealthy && outboxHealthy &&
            owner.userId.value == userId &&
            (namedResult == null || namedResult is MlsNamedGroupOutcome.Ready)
    }
}
