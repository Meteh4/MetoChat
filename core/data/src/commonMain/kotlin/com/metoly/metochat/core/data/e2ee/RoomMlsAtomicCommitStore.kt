@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MlsDedupeMarkerDao
import com.metoly.metochat.core.database.dao.MlsIncomingEventDao
import com.metoly.metochat.core.database.entity.MlsDedupeMarkerEntity
import com.metoly.metochat.core.database.entity.MlsIncomingEventEntity
import kotlinx.coroutines.CancellationException

/**
 * Room-backed implementation of the P03-027 three-part writer.
 *
 * The coordinator owns the single [com.metoly.metochat.core.database.LocalTransactions.write]
 * scope. This class never opens another transaction: group state uses the transaction-aware
 * [MlsGroupStateAccess] primitive path, and the two canonical tables use the DAOs directly. The
 * group-state bytes remain behind [MlsStoragePrimitives]' authenticated vault boundary; event rows
 * contain ciphertext/AAD bytes only and the dedupe row contains a digest, never plaintext.
 */
internal class RoomMlsAtomicCommitStore(
    private val incomingEvents: MlsIncomingEventDao,
    private val dedupeMarkers: MlsDedupeMarkerDao,
    private val ownerId: () -> String?,
) : MlsAtomicCommitStore {

    override suspend fun writeGroupState(
        access: MlsGroupStateAccess,
        state: MlsSerializedGroupState,
    ): MlsAtomicCommitWriteResult = try {
        when (val mutation = access.writeWithinTransaction(state.copyBytes())) {
            MlsStorageMutation.Applied -> MlsAtomicCommitWriteResult.Applied
            is MlsStorageMutation.Refused ->
                MlsAtomicCommitWriteResult.Refused(
                    MlsAtomicCommitWriteRefusal.GroupState(mutation.reason),
                )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
    }

    override suspend fun writeCanonicalMessage(
        message: MlsCanonicalMessageRecord,
    ): MlsAtomicCommitWriteResult {
        val owner = currentOwner()
            ?: return MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
        val groupId = message.copyGroupId()
        val entity = MlsIncomingEventEntity(
            ownerId = owner,
            groupId = groupId.copyOf(),
            canonicalId = message.canonicalId,
            conversationId = message.conversationId,
            eventKind = message.eventKind,
            epoch = message.epoch,
            ciphertext = message.copyCiphertext(),
            authenticatedData = message.copyAuthenticatedData(),
        )
        return try {
            if (incomingEvents.count(owner, groupId, message.canonicalId) > 0L) {
                MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists)
            } else if (incomingEvents.insert(entity) < 0L) {
                MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists)
            } else {
                MlsAtomicCommitWriteResult.Applied
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
        }
    }

    override suspend fun writeDedupeMarker(
        marker: MlsDedupeMarker,
    ): MlsAtomicCommitWriteResult {
        val owner = currentOwner()
            ?: return MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
        val groupId = marker.copyGroupId()
        val entity = MlsDedupeMarkerEntity(
            ownerId = owner,
            groupId = groupId.copyOf(),
            canonicalId = marker.canonicalId,
            contentDigest = marker.copyDigest(),
        )
        return try {
            if (dedupeMarkers.count(owner, groupId, marker.canonicalId) > 0L) {
                MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists)
            } else if (dedupeMarkers.insert(entity) < 0L) {
                MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists)
            } else {
                MlsAtomicCommitWriteResult.Applied
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
        }
    }

    override suspend fun lookupDedupe(request: MlsAtomicCommitRequest): MlsIncomingDedupeLookup {
        val owner = currentOwner() ?: return MlsIncomingDedupeLookup.Refused(
            MlsAtomicCommitWriteRefusal.Unavailable,
        )
        val groupId = request.copyGroupId()
        return try {
            val marker = dedupeMarkers.find(owner, groupId, request.dedupeMarker.canonicalId)
                ?: return MlsIncomingDedupeLookup.Missing
            if (!marker.contentDigest.contentEquals(request.dedupeMarker.copyDigest())) {
                return MlsIncomingDedupeLookup.Refused(MlsAtomicCommitWriteRefusal.ConstraintViolation)
            }
            val event = incomingEvents.find(owner, groupId, request.dedupeMarker.canonicalId)
                ?: return MlsIncomingDedupeLookup.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
            MlsIncomingDedupeLookup.Existing(
                MlsCanonicalMessageRecord(
                    conversationId = event.conversationId,
                    canonicalId = event.canonicalId,
                    eventKind = event.eventKind,
                    epoch = event.epoch,
                    groupId = event.groupId.copyOf(),
                    ciphertext = event.ciphertext.copyOf(),
                    authenticatedData = event.authenticatedData.copyOf(),
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsIncomingDedupeLookup.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
        }
    }

    private fun currentOwner(): String? = ownerId()?.takeIf { it.isNotBlank() }
}
