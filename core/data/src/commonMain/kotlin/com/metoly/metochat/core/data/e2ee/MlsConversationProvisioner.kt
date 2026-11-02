@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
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

/**
 * The app's *new chat* boundary. Never call the legacy create_direct_conversation RPC and
 * then attach an MLS group to it: that RPC can create a plaintext-capable conversation. Only a
 * born-MLS-only ID from [creation] may enter [creator]. Return before the RPC if the native
 * owner/device store is absent; don't create an empty orphan merely to show a new chat.
 *
 * A published Welcome is pending until the other installations independently join, ACK and
 * [activation] confirms an enabled session. The caller may show a waiting conversation but
 * MUST NOT interpret WaitingForOtherDevices as permission to send legacy or MLS content.
 */
internal class MlsConversationProvisioner(
    private val creation: MlsConversationCreationRemoteDataSource,
    private val native: MlsNativeSessionStore?,
    private val creator: MlsInitialGroupCreator?,
    private val activation: MlsInitialActivation?,
    private val intents: MlsBootstrapIntentStore,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun createDirect(friendId: String): MlsCreationOutcome {
        val userId = owner.userId.value ?: return MlsCreationOutcome.SessionChanged
        val store = native ?: return MlsCreationOutcome.Unavailable
        val bootstrap = creator ?: return MlsCreationOutcome.Unavailable
        val activate = activation ?: return MlsCreationOutcome.Unavailable
        val deviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsCreationOutcome.Unavailable
        }
        if (deviceId.isBlank()) return MlsCreationOutcome.Unavailable
        val enrolled = try {
            store.isEnrolled(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsCreationOutcome.Unavailable
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (!enrolled) return MlsCreationOutcome.Unavailable
        val conversationId = try {
            creation.createDirect(friendId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return when (val failure = error.toRemoteFailure()) {
                is RemoteFailure.Domain -> when (failure.code) {
                    RemoteErrorCodes.MLS_CONVERSATION_NOT_FOUND -> MlsCreationOutcome.PeerUnavailable
                    else -> MlsCreationOutcome.Unavailable
                }
                RemoteFailure.SessionExpired -> MlsCreationOutcome.SessionChanged
                RemoteFailure.Network -> MlsCreationOutcome.RemoteUnavailable
                RemoteFailure.Unknown -> MlsCreationOutcome.RemoteUnavailable
            }
        }
        if (owner.userId.value != userId) return MlsCreationOutcome.SessionChanged
        if (conversationId.isBlank()) return MlsCreationOutcome.Unavailable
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
                        if (completed && owner.userId.value == userId) MlsCreationOutcome.Ready(conversationId)
                        else MlsCreationOutcome.Unavailable
                    }
                }
                MlsInitialActivationOutcome.SessionChanged -> MlsCreationOutcome.SessionChanged
                MlsInitialActivationOutcome.UntrustedDirectory -> MlsCreationOutcome.UntrustedDirectory
                // Publication is not activation. Another device may be offline; preserve the
                // exact Welcome and retry activation rather than re-encrypting or downgrading.
                else -> MlsCreationOutcome.WaitingForOtherDevices(conversationId)
            }
            MlsInitialGroupOutcome.SessionChanged -> MlsCreationOutcome.SessionChanged
            MlsInitialGroupOutcome.UntrustedDirectory -> MlsCreationOutcome.UntrustedDirectory
            MlsInitialGroupOutcome.RetryExactWire, MlsInitialGroupOutcome.PackageUnavailable ->
                MlsCreationOutcome.RemoteUnavailable
            MlsInitialGroupOutcome.PublicationConflict, MlsInitialGroupOutcome.IncompleteRoster,
            MlsInitialGroupOutcome.NativeStoreUnavailable -> MlsCreationOutcome.Unavailable
        }
    }
}
