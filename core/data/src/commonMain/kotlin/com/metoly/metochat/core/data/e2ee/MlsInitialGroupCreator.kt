@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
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
 * bootstrap ID before the first claim for an interrupted partial-claim retry to be recoverable;
 * [MlsBootstrapIntentStore] provides that durable owner/device-bound reservation. Neither a
 * directory reply nor a publication result is permission to bypass verify_before_send. New
 * chat creation only calls this coordinator when a single native session store is installed;
 * platform implementations and the subsequent membership Commit path are not yet available.
 */
internal class MlsInitialGroupCreator(
    private val directory: MlsKeyPackageRemoteDataSource,
    private val welcome: MlsInitialWelcomeRemoteDataSource,
    private val native: MlsNativeInitialGroupStore,
    private val intents: MlsBootstrapIntentStore,
    private val owner: LocalDataOwner,
) {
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
        } catch (_: Exception) {
            return MlsInitialGroupOutcome.IncompleteRoster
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
        val claimed = mutableListOf<MlsClaimedKeyPackageDto>()
        val recipients = mutableListOf<MlsWelcomeRecipientDto>()
        for (recipient in roster) {
            if (recipient.userId == userId && recipient.deviceId == senderDeviceId) continue
            val deviceId = recipient.deviceId ?: return MlsInitialGroupOutcome.IncompleteRoster
            val signature = recipient.signatureKey ?: return MlsInitialGroupOutcome.IncompleteRoster
            val packageRow = try {
                welcome.claimInitialPackage(
                    senderDeviceId, conversationId, bootstrapId, recipient.userId, deviceId,
                    recipient.revision, signature,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return MlsInitialGroupOutcome.PackageUnavailable
            }
            if (owner.userId.value != userId) return MlsInitialGroupOutcome.SessionChanged
            if (packageRow.revision != recipient.revision || packageRow.signatureKey != signature ||
                packageRow.credentialIdentity != recipient.credentialIdentity ||
                packageRow.packageRef.isBlank() || packageRow.keyPackage.isBlank()
            ) return MlsInitialGroupOutcome.PackageUnavailable
            claimed += packageRow
            recipients += MlsWelcomeRecipientDto(recipient.userId, deviceId, packageRow.packageRef)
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
        } catch (_: Exception) {
            // The server may have accepted the EXACT wire. Confirm by owner/ID before deciding.
            val confirmed = try {
                welcome.confirm(prepared.conversationId, prepared.bootstrapId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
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

    private fun matches(userId: String, prepared: MlsPreparedWelcomeDto, row: MlsInitialWelcomeDto): Boolean =
        row.senderId == userId && row.senderDeviceId == prepared.senderDeviceId &&
            row.conversationId == prepared.conversationId && row.bootstrapId == prepared.bootstrapId &&
            row.groupId == prepared.groupId && row.epoch == 1L &&
            row.membershipRevision == prepared.membershipRevision &&
            row.wireVersion == prepared.wireVersion && row.welcomeWire == prepared.welcomeWire &&
            row.roster == prepared.roster && row.recipients == prepared.recipients
}
