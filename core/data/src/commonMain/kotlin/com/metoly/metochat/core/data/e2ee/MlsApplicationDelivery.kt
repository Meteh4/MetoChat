@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/**
 * A native, owner-bound, encrypted store's committed outbox row. The native implementation MUST
 * load/recheck the MLS group, authenticated per-device pins and immutable wire from the SAME
 * SQLCipher transaction as the ratchet and locally protected sent history. A Kotlin/Room draft
 * must never implement this interface; the feasibility tool is not a production implementation.
 */
@Serializable
internal data class MlsProtectedAttempt(val ownerId: String, val prepared: MlsPreparedWireDto)

internal interface MlsProtectedOutbox {
    /** Missing, corrupt or wrong-owner rows MUST NOT be reconstructed from a plaintext draft. */
    suspend fun load(clientId: String): MlsProtectedAttempt?

    /** Keep protected history and attach the exact server ID/time/order, but do NOT move the
     * receive cursor past peer messages this device has not opened. */
    suspend fun acknowledge(clientId: String, messageId: String, createdAt: Instant,
        deliveryOrder: Long, senderWasGroupAdmin: Boolean)
}

@Serializable
internal sealed interface MlsDeliveryOutcome {
    @Serializable data class Confirmed(val messageId: String) : MlsDeliveryOutcome
    @Serializable data object NoPreparedWire : MlsDeliveryOutcome
    @Serializable data object ProtectedStoreUnavailable : MlsDeliveryOutcome
    @Serializable data object SessionChanged : MlsDeliveryOutcome
    @Serializable data object NotEnabled : MlsDeliveryOutcome
    @Serializable data object VerificationRequired : MlsDeliveryOutcome
    @Serializable data object StaleEpoch : MlsDeliveryOutcome
    @Serializable data object RetryExactWire : MlsDeliveryOutcome
    /** Read-only lookup found no committed row; only the roster-checked sender may retry its
     * already persisted wire. This is NOT evidence the wire can be re-encrypted or discarded. */
    @Serializable data object ReadbackMissing : MlsDeliveryOutcome
    @Serializable data object ConfirmationUnknown : MlsDeliveryOutcome
}

/**
 * Product send boundary for an ALREADY committed native MLS text wire. It never accepts a draft,
 * plaintext content or media, and never calls legacy send_message/send_encrypted_message.
 *
 * The Android/iOS/Desktop app graphs bind the owner-bound native SQLCipher outbox. Binding it
 * alone does not authorize a send: the current signed native roster/epoch must agree with the
 * active relay before preparation AND exact-wire delivery. Automatic first contact accepts
 * first-observed signers without a separate identity check; it does not prove who owns them.
 */
internal class MlsApplicationDelivery(
    private val outbox: MlsProtectedOutbox,
    private val remote: MlsApplicationRemoteDataSource,
    private val owner: LocalDataOwner,
    private val verifiedForSend: suspend (ownerId: String, conversationId: String) -> Boolean,
) {
    /** Read-only recovery of a PREVIOUSLY persisted wire. A demoted group author may confirm
     * their historical authorized title, but cannot use this method to prepare or send a new one.
     * No relay-state read or verification callback is a substitute for the exact native outbox. */
    suspend fun confirmCommitted(clientId: String): MlsDeliveryOutcome {
        val userId = owner.userId.value ?: return MlsDeliveryOutcome.SessionChanged
        if (clientId.isBlank()) return MlsDeliveryOutcome.NoPreparedWire
        val attempt = try {
            outbox.load(clientId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsDeliveryOutcome.ProtectedStoreUnavailable
        } ?: return MlsDeliveryOutcome.NoPreparedWire
        val prepared = attempt.prepared
        if (attempt.ownerId != userId || owner.userId.value != userId) return MlsDeliveryOutcome.SessionChanged
        if (prepared.clientId != clientId || prepared.conversationId.isBlank() ||
            prepared.groupId.isBlank() || prepared.senderDeviceId.isBlank() ||
            prepared.epoch <= 0 || prepared.membershipRevision <= 0 ||
            prepared.wireVersion != 1 || prepared.wire.isBlank() || prepared.roster.isEmpty()
        ) return MlsDeliveryOutcome.ConfirmationUnknown
        return when (val found = confirm(prepared)) {
            is Confirmation.Found -> acknowledgeIfExact(userId, attempt, found.message)
            Confirmation.Missing -> MlsDeliveryOutcome.ReadbackMissing
            Confirmation.Unavailable -> MlsDeliveryOutcome.RetryExactWire
        }
    }

    suspend fun sendCommitted(clientId: String): MlsDeliveryOutcome {
        val userId = owner.userId.value ?: return MlsDeliveryOutcome.SessionChanged
        val attempt = try {
            outbox.load(clientId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsDeliveryOutcome.ProtectedStoreUnavailable
        } ?: return MlsDeliveryOutcome.NoPreparedWire
        val prepared = attempt.prepared
        if (attempt.ownerId != userId || owner.userId.value != userId) return MlsDeliveryOutcome.SessionChanged
        if (prepared.clientId != clientId || prepared.conversationId.isBlank() ||
            prepared.groupId.isBlank() || prepared.senderDeviceId.isBlank() ||
            prepared.epoch <= 0 || prepared.membershipRevision <= 0 ||
            prepared.wireVersion != 1 || prepared.wire.isBlank() || prepared.roster.isEmpty()
        ) return MlsDeliveryOutcome.ConfirmationUnknown

        val state = try {
            remote.state(prepared.conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsDeliveryOutcome.RetryExactWire
        }
        if (owner.userId.value != userId) return MlsDeliveryOutcome.SessionChanged
        if (state?.enabled != true) return MlsDeliveryOutcome.NotEnabled

        // The group/epoch/FULL signer roster cannot be retargeted after the native ratchet
        // advanced. A changed or missing roster under the SAME epoch is also stale; only read
        // back an exact already-committed wire by client ID, never post it a second time.
        if (state.transitionPending || state.groupId != prepared.groupId ||
            state.epoch != prepared.epoch || state.membershipRevision != prepared.membershipRevision ||
            state.roster != prepared.roster
        ) {
            return when (val confirmed = confirm(prepared)) {
                is Confirmation.Found -> acknowledgeIfExact(userId, attempt, confirmed.message)
                Confirmation.Missing -> MlsDeliveryOutcome.StaleEpoch
                Confirmation.Unavailable -> MlsDeliveryOutcome.RetryExactWire
            }
        }

        // A prepared ciphertext is not permission to transmit it. Reopen the native signed tree
        // and match the active live roster on EVERY attempt, including after a restart. If a
        // previous attempt committed, read-only exact confirmation is safe after state changed.
        val authorized = try {
            verifiedForSend(userId, prepared.conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return MlsDeliveryOutcome.SessionChanged
        if (!authorized) return when (val confirmed = confirm(prepared)) {
            is Confirmation.Found -> acknowledgeIfExact(userId, attempt, confirmed.message)
            Confirmation.Missing, Confirmation.Unavailable -> MlsDeliveryOutcome.VerificationRequired
        }

        val response = try {
            remote.send(prepared)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A timeout may mean the server DID commit. Never generate a new wire or silently
            // remove the local row. A positive read-back must match every bound field below.
            return when (val confirmed = confirm(prepared)) {
                is Confirmation.Found -> acknowledgeIfExact(userId, attempt, confirmed.message)
                Confirmation.Missing, Confirmation.Unavailable -> MlsDeliveryOutcome.RetryExactWire
            }
        }
        return acknowledgeIfExact(userId, attempt, response)
    }

    @Serializable
    private sealed interface Confirmation {
        @Serializable data class Found(val message: MlsApplicationMessageDto) : Confirmation
        @Serializable data object Missing : Confirmation
        @Serializable data object Unavailable : Confirmation
    }

    private suspend fun confirm(prepared: MlsPreparedWireDto): Confirmation = try {
        remote.confirm(prepared.conversationId, prepared.clientId)?.let(Confirmation::Found)
            ?: Confirmation.Missing
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Confirmation.Unavailable
    }

    private suspend fun acknowledgeIfExact(
        userId: String,
        attempt: MlsProtectedAttempt,
        response: MlsApplicationMessageDto,
    ): MlsDeliveryOutcome {
        val prepared = attempt.prepared
        if (owner.userId.value != userId) return MlsDeliveryOutcome.SessionChanged
        if (response.id.isBlank() || response.deliveryOrder <= 0 || response.senderId != userId ||
            response.conversationId != prepared.conversationId ||
            response.clientId != prepared.clientId ||
            response.senderDeviceId != prepared.senderDeviceId ||
            response.groupId != prepared.groupId || response.epoch != prepared.epoch ||
            response.membershipRevision != prepared.membershipRevision ||
            response.wireVersion != prepared.wireVersion || response.wire != prepared.wire ||
            response.roster != prepared.roster
        ) return MlsDeliveryOutcome.ConfirmationUnknown
        val stillPrepared = try {
            outbox.load(prepared.clientId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsDeliveryOutcome.ConfirmationUnknown
        }
        if (stillPrepared != attempt || owner.userId.value != userId) {
            return MlsDeliveryOutcome.SessionChanged
        }
        return try {
            outbox.acknowledge(prepared.clientId, response.id, response.createdAt,
                response.deliveryOrder, response.senderWasGroupAdmin)
            MlsDeliveryOutcome.Confirmed(response.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsDeliveryOutcome.RetryExactWire
        }
    }
}
