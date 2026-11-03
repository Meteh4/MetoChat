@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsDeviceDirectoryRowDto
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsPreparedWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsWelcomeRecipientDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlinx.coroutines.CancellationException

/**
 * FIRST direct/group bootstrap only. On a retry it loads an already committed native Welcome
 * instead of consuming another KeyPackage or advancing MLS again. The caller MUST persist the
 * bootstrap ID before any claim for an unknown-response retry to be recoverable;
 * [MlsBootstrapIntentStore] provides that durable owner/device-bound reservation. Multiple
 * recipients are claimed in one transaction; a single recipient still uses the original RPC.
 * Neither a directory reply nor publication authenticates a first-observed signer. New chat
 * creation calls this coordinator only with an installed owner-bound native session store;
 * sending then requires an active signed tree, matching relay roster/epoch and protected outbox.
 */
internal class MlsInitialGroupCreator(
    private val directory: MlsKeyPackageRemoteDataSource,
    private val welcome: MlsInitialWelcomeRemoteDataSource,
    private val native: MlsNativeInitialGroupStore,
    private val intents: MlsBootstrapIntentStore,
    private val owner: LocalDataOwner,
) {
    private val log = Logger.withTag("MlsInitialSetup")

    suspend fun start(
        conversationId: String, senderDeviceId: String, expectedUserIds: Set<String>,
    ): MlsInitialGroupOutcome {
        val userId = owner.userId.value ?: return MlsInitialGroupOutcome.SessionChanged
        if (conversationId.isBlank() || senderDeviceId.isBlank() ||
            expectedUserIds.isEmpty() || userId in expectedUserIds ||
            expectedUserIds.any { it.isBlank() }
        ) return MlsInitialGroupOutcome.IncompleteRoster
        val existing = try {
            native.loadPrepared(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialGroupOutcome.NativeStoreUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        if (existing != null && (existing.ownerId != userId ||
                existing.prepared.conversationId != conversationId ||
                existing.prepared.senderDeviceId != senderDeviceId ||
                existing.prepared.roster.map { it.userId }.toSet() != expectedUserIds + userId)
        ) return MlsInitialGroupOutcome.PublicationConflict
        val bootstrapId = try {
            intents.reserve(userId, conversationId, senderDeviceId, existing?.prepared?.bootstrapId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialGroupOutcome.NativeStoreUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        if (bootstrapId == null) return MlsInitialGroupOutcome.PublicationConflict
        if (existing != null) return publishExisting(userId, existing)

        val rows = try {
            directory.fetchDirectory(conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS initial setup: directory lookup failed (${remoteTag(error)})" }
            return MlsInitialGroupOutcome.RemoteUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        if (rows.map { it.userId }.toSet() != expectedUserIds + userId) {
            return MlsInitialGroupOutcome.IncompleteRoster
        }
        val roster = completeRoster(rows, userId, senderDeviceId)
            ?: return MlsInitialGroupOutcome.IncompleteRoster
        val trusted = try {
            native.verifyDirectory(userId, conversationId, senderDeviceId, roster)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialGroupOutcome.NativeStoreUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        if (!trusted) return MlsInitialGroupOutcome.UntrustedDirectory
        val targets = roster.filterNot { it.userId == userId && it.deviceId == senderDeviceId }
        // Do not consume a first device's one-time KeyPackage if a later target is depleted.
        // The exact bootstrap ID is durable; the server rolls back the whole target batch.
        val claimed = try {
            if (targets.size == 1) {
                val recipient = targets.single()
                listOf(welcome.claimInitialPackage(senderDeviceId, conversationId, bootstrapId,
                    recipient.userId, requireNotNull(recipient.deviceId), recipient.revision,
                    requireNotNull(recipient.signatureKey)))
            } else welcome.claimInitialPackages(senderDeviceId, conversationId, bootstrapId, targets)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
            log.w { "MLS initial setup: KeyPackage claim failed (${remoteTag(error)})" }
            return MlsInitialGroupOutcome.PackageUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        if (claimed.size != targets.size ||
            claimed.map { it.packageRef }.distinct().size != claimed.size ||
            targets.zip(claimed).any { (recipient, packageRow) ->
                packageRow.revision != recipient.revision ||
                    packageRow.signatureKey != recipient.signatureKey ||
                    packageRow.credentialIdentity != recipient.credentialIdentity ||
                    packageRow.packageRef.isBlank() || packageRow.keyPackage.isBlank()
            }
        ) {
            log.w { "MLS initial setup: KeyPackage claim did not match the pinned roster" }
            return MlsInitialGroupOutcome.PackageUnavailable
        }
        val recipients = targets.zip(claimed).map { (recipient, packageRow) ->
            MlsWelcomeRecipientDto(recipient.userId, requireNotNull(recipient.deviceId),
                packageRow.packageRef)
        }
        val prepared = try {
            native.prepareInitial(
                userId, conversationId, bootstrapId, senderDeviceId,
                rows.first().membershipRevision, roster, claimed,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A native failure after commit is still an unknown outcome. The next call MUST load
            // the persisted attempt, never automatically consume a second set of packages.
            return MlsInitialGroupOutcome.NativeStoreUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        if (prepared.ownerId != userId || prepared.prepared.conversationId != conversationId ||
            prepared.prepared.bootstrapId != bootstrapId ||
            prepared.prepared.senderDeviceId != senderDeviceId ||
            prepared.prepared.membershipRevision != rows.first().membershipRevision ||
            prepared.prepared.roster != roster || prepared.prepared.recipients != recipients
        ) return MlsInitialGroupOutcome.PublicationConflict
        return publishExisting(userId, prepared)
    }

    private fun completeRoster(
        rows: List<MlsDeviceDirectoryRowDto>, userId: String, senderDeviceId: String,
    ): List<MlsWireRecipientDto>? {
        if (rows.size !in 2..256) return null
        val revision = rows.first().membershipRevision
        if (revision <= 0 || rows.any { it.membershipRevision != revision }) return null
        val identities = mutableSetOf<Pair<String, String>>()
        val keys = mutableSetOf<String>()
        val roster = rows.map { row ->
            val deviceId = row.deviceId ?: return null
            val signature = row.signatureKey ?: return null
            val identity = row.credentialIdentity ?: return null
            if (row.revision <= 0 || signature.isBlank() ||
                identity != "metochat:mls:v1:${row.userId}:$deviceId" ||
                !identities.add(row.userId to deviceId) || !keys.add(signature)
            ) return null
            MlsWireRecipientDto(row.userId, row.revision, deviceId, signature, identity)
        }.sortedWith(compareBy(MlsWireRecipientDto::userId, MlsWireRecipientDto::deviceId))
        if (roster.count { it.userId == userId && it.deviceId == senderDeviceId } != 1) return null
        return roster
    }

    private suspend fun publishExisting(userId: String, attempt: MlsProtectedWelcome): MlsInitialGroupOutcome {
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        val prepared = attempt.prepared
        if (attempt.ownerId != userId || prepared.groupId.isBlank() ||
            prepared.welcomeWire.isBlank() || prepared.wireVersion != 1 ||
            prepared.membershipRevision <= 0 || prepared.roster.size != prepared.recipients.size + 1
        ) return MlsInitialGroupOutcome.NativeStoreUnavailable
        val result = try {
            welcome.publish(prepared)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val failure = error.toRemoteFailure()
            // A competing initializer may already own this direct chat. Retrying our distinct
            // native Welcome forever would never succeed; do not erase or replace its ratchet.
            if (failure is RemoteFailure.Domain && failure.code in setOf("ML024", "ML022")) {
                log.w { "MLS initial setup: conflicting Welcome already owns the relay" }
                return MlsInitialGroupOutcome.PublicationConflict
            }
            if (failure is RemoteFailure.Domain && failure.code in setOf("ML017", "ML015", "ML007")) {
                log.w { "MLS initial setup: directory changed before Welcome publication" }
                return MlsInitialGroupOutcome.UntrustedDirectory
            }
            log.w { "MLS initial setup: Welcome publication unconfirmed (${remoteTag(error)})" }
            // The server may have accepted the EXACT wire. Confirm by owner/ID before deciding.
            val confirmed = try {
                welcome.confirm(prepared.conversationId, prepared.bootstrapId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (confirmError: Exception) {
                log.w { "MLS initial setup: Welcome confirmation failed (${remoteTag(confirmError)})" }
                return MlsInitialGroupOutcome.RetryExactWire
            }
            if (confirmed == null) return MlsInitialGroupOutcome.RetryExactWire
            if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
            return if (matches(userId, prepared, confirmed)) {
                MlsInitialGroupOutcome.Published(prepared.bootstrapId)
            } else {
                MlsInitialGroupOutcome.PublicationConflict
            }
        }
        if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
        return if (matches(userId, prepared, result)) {
            MlsInitialGroupOutcome.Published(prepared.bootstrapId)
        } else {
            MlsInitialGroupOutcome.PublicationConflict
        }
    }

    /** Domain code or transport category only; never log a URL, token, device ID or MLS wire. */
    private fun remoteTag(error: Exception): String = when (val failure = error.toRemoteFailure()) {
        is RemoteFailure.Domain -> failure.code
        RemoteFailure.Network -> "transport"
        RemoteFailure.SessionExpired -> "session"
        RemoteFailure.Unknown -> "unknown"
    }

    private fun matches(userId: String, prepared: MlsPreparedWelcomeDto, row: MlsInitialWelcomeDto): Boolean =
        row.senderId == userId && row.senderDeviceId == prepared.senderDeviceId &&
            row.conversationId == prepared.conversationId && row.bootstrapId == prepared.bootstrapId &&
            row.groupId == prepared.groupId && row.epoch == 1L &&
            row.membershipRevision == prepared.membershipRevision &&
            row.wireVersion == prepared.wireVersion && row.welcomeWire == prepared.welcomeWire &&
            row.roster == prepared.roster && row.recipients == prepared.recipients
}
