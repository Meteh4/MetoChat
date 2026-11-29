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
    ): MlsAtomicCommitWriteResult {
        val bytes = state.copyBytes()
        return try {
            when (val mutation = access.writeWithinTransaction(bytes)) {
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
        } finally {
            bytes.fill(0)
        }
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
            if (incomingEvents.insert(entity) < 0L) {
                MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists)
            } else {
                MlsAtomicCommitWriteResult.Applied
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
        } finally {
            groupId.fill(0)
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
            if (dedupeMarkers.insert(entity) < 0L) {
                MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists)
            } else {
                MlsAtomicCommitWriteResult.Applied
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
        } finally {
            groupId.fill(0)
        }
    }

    override suspend fun lookupDedupe(request: MlsAtomicCommitRequest): MlsIncomingDedupeLookup {
        val owner = currentOwner() ?: return MlsIncomingDedupeLookup.Refused(
            MlsAtomicCommitWriteRefusal.Unavailable,
        )
        val groupId = request.copyGroupId()
        val requestDigest = request.dedupeMarker.copyDigest()
        return try {
            val marker = dedupeMarkers.find(owner, groupId, request.dedupeMarker.canonicalId).firstOrNull()
                ?: return MlsIncomingDedupeLookup.Missing
            if (!marker.contentDigest.contentEquals(requestDigest)) {
                return MlsIncomingDedupeLookup.Refused(MlsAtomicCommitWriteRefusal.ConstraintViolation)
            }
            val event = incomingEvents.find(owner, groupId, request.dedupeMarker.canonicalId).firstOrNull()
                ?: return MlsIncomingDedupeLookup.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
            // The digest alone is not the full canonical event identity: the same ciphertext can
            // arrive with a changed conversation, kind, epoch, or authenticated-data projection.
            // Refuse rather than replaying an unrelated event or deleting its recovery journal.
            if (!event.matchesCanonical(request.canonicalMessage)) {
                return MlsIncomingDedupeLookup.Refused(MlsAtomicCommitWriteRefusal.ConstraintViolation)
            }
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
        } finally {
            groupId.fill(0)
            requestDigest.fill(0)
        }
    }

    private fun MlsIncomingEventEntity.matchesCanonical(expected: MlsCanonicalMessageRecord): Boolean {
        val expectedGroup = expected.copyGroupId()
        val expectedCiphertext = expected.copyCiphertext()
        val expectedAad = expected.copyAuthenticatedData()
        return try {
            canonicalId == expected.canonicalId &&
                conversationId == expected.conversationId &&
                eventKind == expected.eventKind &&
                epoch == expected.epoch &&
                groupId.contentEquals(expectedGroup) &&
                ciphertext.contentEquals(expectedCiphertext) &&
                authenticatedData.contentEquals(expectedAad)
        } finally {
            expectedGroup.fill(0)
            expectedCiphertext.fill(0)
            expectedAad.fill(0)
        }
    }

    private fun currentOwner(): String? = ownerId()?.takeIf { it.isNotBlank() }
}
