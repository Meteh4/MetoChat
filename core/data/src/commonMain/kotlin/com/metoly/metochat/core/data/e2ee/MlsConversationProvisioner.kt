@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface MlsCreationOutcome {
    @Serializable data class Ready(val conversationId: String) : MlsCreationOutcome
    @Serializable data class WaitingForOtherDevices(val conversationId: String) : MlsCreationOutcome
    @Serializable data object Unavailable : MlsCreationOutcome
    /** An unconfirmed server/package/setup result, not proof of lost internet connectivity. */
    @Serializable data object RemoteUnavailable : MlsCreationOutcome
    /** A transport exception from an actual authenticated RPC. */
    @Serializable data object NetworkUnavailable : MlsCreationOutcome
    @Serializable data object UntrustedDirectory : MlsCreationOutcome
    /** The MLS RPC hides blocked and non-friend targets behind the same ML006 refusal. */
    @Serializable data object PeerUnavailable : MlsCreationOutcome
    @Serializable data object SessionChanged : MlsCreationOutcome
}

internal enum class MlsDirectBirthReplay { Complete, Incomplete, SessionChanged }

/** A direct birth must survive a lost reply even BEFORE a Welcome or Room bootstrap reservation
 * exists. Only an owner/device-bound peer UUID is reserved in Room before the idempotent MLS-only
 * RPC. The native store remains mandatory for all MLS claims, ratchets, Welcome and send history.
 * Activation, not the RPC, makes the chat ready; neither grants independent send verification. */
internal class MlsConversationProvisioner(
    private val creation: MlsConversationCreationRemoteDataSource,
    private val native: MlsNativeSessionStore?,
    private val creator: MlsInitialGroupCreator?,
    private val activation: MlsInitialActivation?,
    private val intents: MlsBootstrapIntentStore,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher,
    private val directBirths: MlsDirectBirthIntentStore? = null,
    private val registeredDevice: MlsRegisteredDeviceSetup? = null,
    private val application: MlsApplicationRemoteDataSource? = null,
    private val incoming: MlsInitialWelcomeReceiver? = null,
) {
    private val mutex = Mutex()
    private val log = Logger.withTag("MlsDirectSetup")

    suspend fun createDirect(friendId: String): MlsCreationOutcome = mutex.withLock {
        val userId = owner.userId.value ?: return@withLock MlsCreationOutcome.SessionChanged
        if (!canonical(friendId) || friendId == userId) return@withLock MlsCreationOutcome.Unavailable
        val store = native ?: run {
            log.w { "MLS direct setup: native provider not initialized" }
            return@withLock MlsCreationOutcome.Unavailable
        }
        val bootstrap = creator ?: return@withLock MlsCreationOutcome.Unavailable
        val activate = activation ?: return@withLock MlsCreationOutcome.Unavailable
        val births = directBirths ?: return@withLock MlsCreationOutcome.Unavailable
        val state = application ?: return@withLock MlsCreationOutcome.Unavailable
        val receiver = incoming ?: return@withLock MlsCreationOutcome.Unavailable
        var deviceId = enrolledDevice(userId, store)
        if (owner.userId.value != userId) return@withLock MlsCreationOutcome.SessionChanged
        if (deviceId == null) {
            // Startup registration may still be running (or a first attempt may have failed).
            // An explicit retry uses the SAME registered-session/onboarding path; it must never
            // provision a signer from a directory reply or before the server confirms this session.
            val setup = registeredDevice ?: return@withLock MlsCreationOutcome.Unavailable
            val requestedId = try {
                withContext(ioDispatcher) { identity.deviceInfo().deviceId }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                log.w { "MLS direct setup: installation identity unavailable" }
                return@withLock MlsCreationOutcome.Unavailable
            }
            if (owner.userId.value != userId) return@withLock MlsCreationOutcome.SessionChanged
            val outcome = try {
                setup.ensureForChat(userId, requestedId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                log.w { "MLS direct setup: registered onboarding failed closed" }
                return@withLock MlsCreationOutcome.Unavailable
            }
            if (owner.userId.value != userId) return@withLock MlsCreationOutcome.SessionChanged
            when (outcome) {
                is MlsEnrollmentOutcome.Available -> Unit
                MlsEnrollmentOutcome.SessionChanged -> return@withLock MlsCreationOutcome.SessionChanged
                MlsEnrollmentOutcome.NativeUnavailable -> return@withLock MlsCreationOutcome.Unavailable
                MlsEnrollmentOutcome.RemoteUnavailable, MlsEnrollmentOutcome.RetryExactPackages ->
                    return@withLock MlsCreationOutcome.RemoteUnavailable
            }
            deviceId = enrolledDevice(userId, store)
            if (deviceId == null && owner.userId.value == userId) {
                log.w { "MLS direct setup: native identity absent after onboarding" }
            }
        }
        if (owner.userId.value != userId) return@withLock MlsCreationOutcome.SessionChanged
        val readyDeviceId = deviceId ?: return@withLock MlsCreationOutcome.Unavailable
        val reserved = try {
            births.reserve(userId, readyDeviceId, friendId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return@withLock MlsCreationOutcome.SessionChanged
        if (!reserved) {
            log.w { "MLS direct setup: local birth reservation unavailable" }
            return@withLock MlsCreationOutcome.Unavailable
        }
        continueDirect(userId, readyDeviceId, friendId, store, bootstrap, activate, births, state, receiver)
    }

    /** Foreground/reconnect replay of all initiator-owned requests, including one whose RPC
     * committed just before its response vanished. A failed/blocked peer does not strand a
     * different direct chat; no new request is invented from a server directory response. */
    suspend fun resumeAllPending(): MlsDirectBirthReplay = mutex.withLock {
        val userId = owner.userId.value ?: return@withLock MlsDirectBirthReplay.SessionChanged
        val store = native ?: return@withLock MlsDirectBirthReplay.Incomplete
        val bootstrap = creator ?: return@withLock MlsDirectBirthReplay.Incomplete
        val activate = activation ?: return@withLock MlsDirectBirthReplay.Incomplete
        val births = directBirths ?: return@withLock MlsDirectBirthReplay.Incomplete
        val state = application ?: return@withLock MlsDirectBirthReplay.Incomplete
        val receiver = incoming ?: return@withLock MlsDirectBirthReplay.Incomplete
        val deviceId = enrolledDevice(userId, store)
            ?: return@withLock if (owner.userId.value != userId) MlsDirectBirthReplay.SessionChanged
                else MlsDirectBirthReplay.Incomplete
        val pending = try {
            births.pending(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock MlsDirectBirthReplay.Incomplete
        }
        if (owner.userId.value != userId) return@withLock MlsDirectBirthReplay.SessionChanged
        var complete = true
        for (peerId in pending) {
            if (owner.userId.value != userId) return@withLock MlsDirectBirthReplay.SessionChanged
            if (!canonical(peerId) || peerId == userId) {
                complete = false
                continue
            }
            val outcome = try {
                continueDirect(userId, deviceId, peerId, store, bootstrap, activate, births, state, receiver)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                MlsCreationOutcome.Unavailable
            }
            if (owner.userId.value != userId || outcome == MlsCreationOutcome.SessionChanged) {
                return@withLock MlsDirectBirthReplay.SessionChanged
            }
            if (outcome !is MlsCreationOutcome.Ready) complete = false
        }
        if (complete) MlsDirectBirthReplay.Complete else MlsDirectBirthReplay.Incomplete
    }

    private suspend fun enrolledDevice(userId: String, store: MlsNativeSessionStore): String? {
        val deviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        if (deviceId.isBlank() || owner.userId.value != userId) return null
        val enrolled = try {
            store.isEnrolled(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        return deviceId.takeIf { enrolled && owner.userId.value == userId }
    }

    private suspend fun continueDirect(
        userId: String, deviceId: String, friendId: String,
        store: MlsNativeSessionStore, bootstrap: MlsInitialGroupCreator,
        activate: MlsInitialActivation, births: MlsDirectBirthIntentStore,
        state: MlsApplicationRemoteDataSource, receiver: MlsInitialWelcomeReceiver,
    ): MlsCreationOutcome {
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        val conversationId = try {
            creation.createDirect(friendId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return when (val failure = error.toRemoteFailure()) {
                is RemoteFailure.Domain -> when (failure.code) {
                    RemoteErrorCodes.MLS_CONVERSATION_NOT_FOUND -> MlsCreationOutcome.PeerUnavailable
                    "ML024" -> {
                        log.w { "MLS direct setup: existing legacy conversation cannot become MLS-from-birth" }
                        MlsCreationOutcome.Unavailable
                    }
                    else -> {
                        log.w { "MLS direct setup: conversation RPC refused" }
                        MlsCreationOutcome.Unavailable
                    }
                }
                RemoteFailure.SessionExpired -> MlsCreationOutcome.SessionChanged
                RemoteFailure.Network -> {
                    log.w { "MLS direct setup: birth RPC transport unavailable" }
                    MlsCreationOutcome.NetworkUnavailable
                }
                RemoteFailure.Unknown -> {
                    log.w { "MLS direct setup: birth RPC failed without a transport error" }
                    MlsCreationOutcome.RemoteUnavailable
                }
            }
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (!canonical(conversationId)) return MlsCreationOutcome.Unavailable
        // A committed initial Welcome stays in the native outbox after activation. Later
        // membership Commits can advance its epoch and account-wide pins, so loading that old
        // Welcome as a *retry* may correctly refuse it. First reopen an already-enabled chat
        // against the CURRENT signed tree and relay, without touching its original outbox.
        // During a pending Commit neither the old nor the proposed epoch is sendable; do not
        // retry an initial Welcome or clear any intent before the transition is confirmed.
        val localGroup = try {
            store.hasLocalGroup(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (localGroup) {
            val live = try {
                state.state(conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null // An uncertain relay read cannot authorize reopening; retain exact retries.
            }
            if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
            if (live?.enabled == true) {
                if (live.transitionPending) {
                    log.i { "MLS direct setup: existing group has a pending relay Commit" }
                    return MlsCreationOutcome.WaitingForOtherDevices(conversationId)
                }
                if (matchesExisting(userId, deviceId, friendId, conversationId, store, live)) {
                    log.i { "MLS direct setup: existing signed group matches the enabled relay" }
                    return completeExistingBirth(userId, deviceId, friendId, conversationId, births)
                }
            }
        }
        // The direct-birth RPC is idempotent across BOTH people. If the peer has already
        // published a Welcome, never consume another KeyPackage or build a competing group.
        // Otherwise, a persisted native attempt may retry only its exact prepared wire.
        val prepared = try {
            store.loadPrepared(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS direct setup: prepared Welcome read failed: ${safeMlsNativeStatus(error)}" }
            return MlsCreationOutcome.Unavailable
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (prepared == null) {
            when (val existing = openExisting(userId, deviceId, friendId, conversationId, store, state, receiver)) {
                is MlsCreationOutcome.Ready ->
                    return completeExistingBirth(userId, deviceId, friendId, conversationId, births)
                null -> Unit
                else -> return existing
            }
        } else {
            // The initiator's durable Welcome outbox remains after activation. On a restart or
            // after deleting a chat from the list, the already-active signed group may be opened
            // without re-publishing its Welcome. Require the SAME native group, complete roster,
            // epoch, owner and installation before clearing only the public retry IDs. If the
            // relay is not active or the comparison fails, retain the exact prepared attempt.
            val active = try {
                state.state(conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
            if (active?.enabled == true &&
                matchesExisting(userId, deviceId, friendId, conversationId, store, active)) {
                log.i { "MLS direct setup: existing initiator group matches the enabled relay" }
                return completeExistingBirth(userId, deviceId, friendId, conversationId, births)
            }
        }
        return when (val started = bootstrap.start(conversationId, deviceId, setOf(friendId))) {
            is MlsInitialGroupOutcome.Published -> when (activate.activate(conversationId, deviceId)) {
                is MlsInitialActivationOutcome.Enabled -> {
                    if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
                    // A live enabled flag and a persisted Welcome are not enough to navigate
                    // into a chat: the SAME native application store must still reopen the
                    // signed tree against the exact active roster. An offline recipient's ACK
                    // is deliberately NOT part of this check or of sender activation.
                    val live = try {
                        state.state(conversationId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        return remoteError(error, "post-activation send readiness")
                    }
                    if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
                    if (live == null || !matchesExisting(userId, deviceId, friendId,
                            conversationId, store, live)) {
                        log.w { "MLS direct setup: activated relay cannot open a matching native group" }
                        return MlsCreationOutcome.Unavailable
                    }
                    val completed = try {
                        intents.complete(userId, conversationId, deviceId, started.bootstrapId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (owner.userId.value != userId) MlsCreationOutcome.SessionChanged
                    else if (!completed) MlsCreationOutcome.Unavailable
                    else {
                        val cleared = try {
                            births.complete(userId, deviceId, friendId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            false
                        }
                        if (owner.userId.value != userId) MlsCreationOutcome.SessionChanged
                        else if (cleared) MlsCreationOutcome.Ready(conversationId)
                        else MlsCreationOutcome.Unavailable
                    }
                }
                MlsInitialActivationOutcome.SessionChanged -> MlsCreationOutcome.SessionChanged
                MlsInitialActivationOutcome.UntrustedDirectory -> MlsCreationOutcome.UntrustedDirectory
                // Publication is not activation. Preserve the exact Welcome for the next pass.
                else -> MlsCreationOutcome.WaitingForOtherDevices(conversationId)
            }
            MlsInitialGroupOutcome.SessionChanged -> MlsCreationOutcome.SessionChanged
            MlsInitialGroupOutcome.UntrustedDirectory -> {
                log.w { "MLS direct setup: device directory differs from first-observed pins" }
                MlsCreationOutcome.UntrustedDirectory
            }
            MlsInitialGroupOutcome.RetryExactWire, MlsInitialGroupOutcome.PackageUnavailable,
            MlsInitialGroupOutcome.RemoteUnavailable -> MlsCreationOutcome.RemoteUnavailable
            MlsInitialGroupOutcome.PublicationConflict -> {
                log.w { "MLS direct setup: prepared Welcome conflicts with the relay" }
                MlsCreationOutcome.Unavailable
            }
            MlsInitialGroupOutcome.IncompleteRoster -> {
                log.w { "MLS direct setup: device directory incomplete" }
                MlsCreationOutcome.Unavailable
            }
            MlsInitialGroupOutcome.NativeStoreUnavailable -> {
                log.w { "MLS direct setup: native Welcome store unavailable" }
                MlsCreationOutcome.Unavailable
            }
        }
    }

    /** A previously published peer Welcome must be accepted on THIS installation before a
     * second direct-chat tap can open the existing conversation. A server enabled flag is never
     * enough on its own: the native signed tree and pinned roster must match exactly. */
    private suspend fun openExisting(
        userId: String, deviceId: String, friendId: String, conversationId: String,
        store: MlsNativeSessionStore, state: MlsApplicationRemoteDataSource,
        receiver: MlsInitialWelcomeReceiver,
    ): MlsCreationOutcome? {
        val live = try {
            state.state(conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return remoteError(error, "existing session lookup")
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (live?.enabled == true) {
            if (matchesExisting(userId, deviceId, friendId, conversationId, store, live)) {
                log.i { "MLS direct setup: existing native group matches the enabled relay" }
                return MlsCreationOutcome.Ready(conversationId)
            }
            // A conflicting local group cannot be replaced with a server-provided Welcome.
            val localGroup = try {
                store.hasLocalGroup(userId, conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return MlsCreationOutcome.Unavailable
            }
            if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
            if (localGroup) {
                log.w { "MLS direct setup: existing native group differs from enabled relay" }
                return MlsCreationOutcome.UntrustedDirectory
            }
        }
        // A disabled session, when present, is still protected. Try to accept its Welcome,
        // but never start a second group if the recipient has not received it yet.
        val received = receiver.receive(conversationId, deviceId)
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        return when (received) {
            is MlsInitialJoinOutcome.Acknowledged, is MlsInitialJoinOutcome.ReceiptPending -> {
                val activated = try {
                    state.state(conversationId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    return remoteError(error, "joined session lookup")
                }
                if (owner.userId.value != userId) MlsCreationOutcome.SessionChanged
                else if (activated?.enabled == true) {
                    if (matchesExisting(userId, deviceId, friendId, conversationId, store, activated)) {
                        MlsCreationOutcome.Ready(conversationId)
                    } else MlsCreationOutcome.UntrustedDirectory
                } else MlsCreationOutcome.WaitingForOtherDevices(conversationId)
            }
            MlsInitialJoinOutcome.NoWelcome -> {
                if (live?.enabled == true) MlsCreationOutcome.Unavailable
                else if (live != null) MlsCreationOutcome.WaitingForOtherDevices(conversationId)
                else {
                    val localGroup = try {
                        store.hasLocalGroup(userId, conversationId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        return MlsCreationOutcome.Unavailable
                    }
                    if (owner.userId.value != userId) MlsCreationOutcome.SessionChanged
                    else if (localGroup) MlsCreationOutcome.WaitingForOtherDevices(conversationId)
                    else null
                }
            }
            MlsInitialJoinOutcome.SessionChanged -> MlsCreationOutcome.SessionChanged
            MlsInitialJoinOutcome.RemoteUnavailable -> MlsCreationOutcome.RemoteUnavailable
            MlsInitialJoinOutcome.InvalidEnvelope, MlsInitialJoinOutcome.NativeRejected ->
                MlsCreationOutcome.UntrustedDirectory
            MlsInitialJoinOutcome.NativeStoreUnavailable -> MlsCreationOutcome.Unavailable
        }
    }

    private suspend fun matchesExisting(
        userId: String, deviceId: String, friendId: String, conversationId: String,
        store: MlsNativeSessionStore, live: MlsConversationStateDto,
    ): Boolean {
        if (!live.enabled || live.transitionPending || owner.userId.value != userId) return false
        var nativeStage = "comparison snapshot"
        return try {
            val local = store.localComparisonSnapshot(userId, conversationId)
            val refusal = when {
                local.ownDeviceId != deviceId -> "installation changed"
                local.roster.map { it.userId }.toSet() != setOf(userId, friendId) ->
                    "signed peer set differs"
                local.roster != live.roster -> "native roster differs from relay"
                MlsDeviceRosterComparison.compare(userId, local, live) == null ->
                    "native group or epoch differs from relay"
                else -> null
            }
            if (refusal != null) {
                log.w { "MLS direct setup: $refusal" }
                return false
            }
            if (owner.userId.value != userId) return false
            nativeStage = "native group open"
            val joined = store.hasLocalGroup(userId, conversationId)
            if (!joined) log.w { "MLS direct setup: native group missing from this installation" }
            joined && owner.userId.value == userId
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS direct setup: $nativeStage failed: ${safeMlsNativeStatus(error)}" }
            false
        }
    }

    /** Remove only public Room retry IDs after a native-authenticated joined group matches the
     * enabled server epoch. This does not independently verify identity or allow sending.
     * No native attempt, pins or protected history are deleted here. */
    private suspend fun completeExistingBirth(
        userId: String, deviceId: String, friendId: String, conversationId: String,
        births: MlsDirectBirthIntentStore,
    ): MlsCreationOutcome {
        val pending = try {
            intents.pending(userId, deviceId).singleOrNull { it.conversationId == conversationId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsCreationOutcome.Unavailable
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (pending != null) {
            val cleared = try {
                intents.complete(userId, conversationId, deviceId, pending.bootstrapId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
            if (!cleared) return MlsCreationOutcome.Unavailable
        }
        val cleared = try {
            births.complete(userId, deviceId, friendId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        return if (cleared) MlsCreationOutcome.Ready(conversationId) else MlsCreationOutcome.Unavailable
    }

    private fun remoteError(error: Exception, stage: String): MlsCreationOutcome =
        when (val failure = error.toRemoteFailure()) {
            RemoteFailure.Network -> {
                log.w { "MLS direct setup: $stage transport unavailable" }
                MlsCreationOutcome.NetworkUnavailable
            }
            RemoteFailure.SessionExpired -> MlsCreationOutcome.SessionChanged
            is RemoteFailure.Domain -> {
                log.w { "MLS direct setup: $stage refused (${failure.code})" }
                MlsCreationOutcome.RemoteUnavailable
            }
            RemoteFailure.Unknown -> {
                log.w { "MLS direct setup: $stage failed without a transport error" }
                MlsCreationOutcome.RemoteUnavailable
            }
        }

    private fun canonical(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)
}
