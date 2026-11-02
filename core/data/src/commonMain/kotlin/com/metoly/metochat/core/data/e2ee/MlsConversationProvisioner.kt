@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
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
    @Serializable data object RemoteUnavailable : MlsCreationOutcome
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
        continueDirect(userId, readyDeviceId, friendId, bootstrap, activate, births)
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
                continueDirect(userId, deviceId, peerId, bootstrap, activate, births)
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
        bootstrap: MlsInitialGroupCreator, activate: MlsInitialActivation,
        births: MlsDirectBirthIntentStore,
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
                RemoteFailure.Network, RemoteFailure.Unknown -> MlsCreationOutcome.RemoteUnavailable
            }
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (!canonical(conversationId)) return MlsCreationOutcome.Unavailable
        return when (val started = bootstrap.start(conversationId, deviceId, setOf(friendId))) {
            is MlsInitialGroupOutcome.Published -> when (activate.activate(conversationId, deviceId)) {
                is MlsInitialActivationOutcome.Enabled -> {
                    if (owner.userId.value != userId) MlsCreationOutcome.SessionChanged
                    else {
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
            MlsInitialGroupOutcome.RetryExactWire, MlsInitialGroupOutcome.PackageUnavailable ->
                MlsCreationOutcome.RemoteUnavailable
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

    private fun canonical(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)
}
