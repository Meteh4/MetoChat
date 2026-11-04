@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsPreparedWelcomeDto
import kotlinx.coroutines.CancellationException

internal sealed interface MlsInitialActivationOutcome {
    data class Enabled(val groupId: String) : MlsInitialActivationOutcome
    data object NoPreparedWelcome : MlsInitialActivationOutcome
    data object NativeStoreUnavailable : MlsInitialActivationOutcome
    data object SessionChanged : MlsInitialActivationOutcome
    data object PublicationUnconfirmed : MlsInitialActivationOutcome
    data object PublicationConflict : MlsInitialActivationOutcome
    data object UntrustedDirectory : MlsInitialActivationOutcome
    data object RetryActivation : MlsInitialActivationOutcome
    data object ConfirmationUnknown : MlsInitialActivationOutcome
}

/**
 * Cut over the *initial* MLS group after the owner-bound native group and complete immutable
 * Welcome have been published. Recipients may join later; an ACK is recorded only after THEIR
 * actual native join, never fabricated for sender activation. Publication alone is not enough:
 * the server still requires the exact frozen recipient roster, and the native store must prove
 * the sender owns the durable group and its first-observed device pins. Re-run after reconnect:
 * activation is idempotent, and an unknown RPC result is confirmed by reading the exact state.
 *
 * This initial activation does not handle later membership changes. The creation path invokes it
 * with the owner-bound native store used for Welcome and messages. A send still needs the full
 * signed native tree, active live relay roster/epoch and protected-outbox checks; no user code.
 */
internal class MlsInitialActivation(
    private val welcome: MlsInitialWelcomeRemoteDataSource,
    private val application: MlsApplicationRemoteDataSource,
    private val native: MlsNativeInitialGroupStore,
    private val owner: LocalDataOwner,
) {
    suspend fun activate(
        conversationId: String, senderDeviceId: String, repairNamedGroupRevision: Boolean = false,
    ): MlsInitialActivationOutcome {
        val userId = owner.userId.value ?: return MlsInitialActivationOutcome.SessionChanged
        if (conversationId.isBlank() || senderDeviceId.isBlank()) {
            return MlsInitialActivationOutcome.NoPreparedWelcome
        }
        val attempt = try {
            native.loadPrepared(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialActivationOutcome.NativeStoreUnavailable
        } ?: return MlsInitialActivationOutcome.NoPreparedWelcome
        if (owner.userId.value != userId || attempt.ownerId != userId) {
            return MlsInitialActivationOutcome.SessionChanged
        }
        val prepared = attempt.prepared
        if (prepared.conversationId != conversationId || prepared.senderDeviceId != senderDeviceId ||
            prepared.bootstrapId.isBlank() || prepared.groupId.isBlank() ||
            prepared.membershipRevision <= 0 || prepared.wireVersion != 1 ||
            prepared.welcomeWire.isBlank() || prepared.roster.size != prepared.recipients.size + 1
        ) return MlsInitialActivationOutcome.PublicationConflict
        val trusted = try {
            native.verifyDirectory(userId, conversationId, senderDeviceId, prepared.roster)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialActivationOutcome.NativeStoreUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialActivationOutcome.SessionChanged
        if (!trusted) return MlsInitialActivationOutcome.UntrustedDirectory
        val published = try {
            welcome.confirm(conversationId, prepared.bootstrapId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialActivationOutcome.RetryActivation
        } ?: return MlsInitialActivationOutcome.PublicationUnconfirmed
        if (owner.userId.value != userId) return MlsInitialActivationOutcome.SessionChanged
        if (!matches(userId, prepared, published)) return MlsInitialActivationOutcome.PublicationConflict
        if (repairNamedGroupRevision) {
            // Only the author with the exact owner-bound prepared Welcome requests recovery.
            // Never touch an already active group (a title may still be awaiting its native ACK).
            val prior = try {
                application.state(conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return MlsInitialActivationOutcome.RetryActivation
            }
            if (owner.userId.value != userId) return MlsInitialActivationOutcome.SessionChanged
            if (prior?.enabled != true) {
                val safe = try {
                    welcome.repairInitialGroupRevision(conversationId, prepared.bootstrapId,
                        senderDeviceId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return MlsInitialActivationOutcome.RetryActivation
                }
                if (owner.userId.value != userId) return MlsInitialActivationOutcome.SessionChanged
                if (!safe) return MlsInitialActivationOutcome.RetryActivation
            }
        }
        // A timeout may occur AFTER the server committed. Never create or publish a second group.
        try {
            welcome.activate(conversationId, prepared.bootstrapId, senderDeviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Confirm the exact state below. A timeout cannot justify another Welcome.
        }
        if (owner.userId.value != userId) return MlsInitialActivationOutcome.SessionChanged
        val state = try {
            application.state(conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialActivationOutcome.RetryActivation
        }
        if (owner.userId.value != userId) return MlsInitialActivationOutcome.SessionChanged
        if (state?.enabled != true) return MlsInitialActivationOutcome.RetryActivation
        if (state.groupId != prepared.groupId || state.epoch != 1L ||
            state.membershipRevision != prepared.membershipRevision ||
            state.roster != prepared.roster || state.transitionPending
        ) return MlsInitialActivationOutcome.ConfirmationUnknown
        // The network read cannot replace native ratchet/pin state. Reopen once more before
        // reporting enabled, including when the RPC result was lost but state was activated.
        val stillPrepared = try {
            native.loadPrepared(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialActivationOutcome.NativeStoreUnavailable
        }
        if (owner.userId.value != userId || stillPrepared != attempt) {
            return MlsInitialActivationOutcome.SessionChanged
        }
        return MlsInitialActivationOutcome.Enabled(prepared.groupId)
    }

    private fun matches(ownerId: String, prepared: MlsPreparedWelcomeDto, row: MlsInitialWelcomeDto): Boolean =
        row.senderId == ownerId && row.conversationId == prepared.conversationId &&
            row.senderDeviceId == prepared.senderDeviceId && row.bootstrapId == prepared.bootstrapId &&
            row.groupId == prepared.groupId && row.epoch == 1L &&
            row.membershipRevision == prepared.membershipRevision &&
            row.roster == prepared.roster && row.recipients == prepared.recipients &&
            row.welcomeWire == prepared.welcomeWire && row.wireVersion == prepared.wireVersion
}
