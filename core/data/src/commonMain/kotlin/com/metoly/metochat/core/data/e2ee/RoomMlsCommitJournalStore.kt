@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MlsCommitJournalDao
import com.metoly.metochat.core.database.entity.MlsCommitJournalEntity
import kotlinx.coroutines.CancellationException

/**
 * Room adapter for the durable receive journal.
 *
 * Owner scope is resolved from [ownerId], never from a journal request. DAO calls made by the
 * atomic recovery transaction use the same Room writer connection as the event, dedupe, and MLS
 * protected-state writes.
 */
internal class RoomMlsCommitJournalStore(
    private val dao: MlsCommitJournalDao,
    private val ownerId: () -> String?,
) : MlsCommitJournalStore {

    override suspend fun prepare(entry: MlsCommitJournalEntry): MlsJournalMutation {
        val owner = currentOwner() ?: return MlsJournalMutation.Unavailable
        return try {
            val inserted = dao.insert(entry.entity(owner))
            if (inserted >= 0L) {
                MlsJournalMutation.Applied
            } else {
                val existing = dao.find(
                    ownerId = owner,
                    localDeviceId = entry.key.localDeviceId,
                    groupId = entry.key.copyGroupId(),
                    canonicalId = entry.key.canonicalId,
                ).firstOrNull()
                if (existing != null && existing.samePayload(entry)) {
                    MlsJournalMutation.AlreadyExists
                } else {
                    MlsJournalMutation.Conflict
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsJournalMutation.Unavailable
        }
    }

    override suspend fun markProviderApplied(
        key: MlsCommitJournalKey,
        observedPostStateDigest: ByteArray,
        updatedAtMillis: Long,
    ): MlsJournalMutation {
        val owner = currentOwner() ?: return MlsJournalMutation.Unavailable
        return try {
            val changed = dao.markProviderApplied(
                ownerId = owner,
                localDeviceId = key.localDeviceId,
                groupId = key.copyGroupId(),
                canonicalId = key.canonicalId,
                postStateDigest = observedPostStateDigest.copyOf(),
                preparedPhase = MlsCommitJournalPhase.PREPARED,
                providerAppliedPhase = MlsCommitJournalPhase.PROVIDER_APPLIED,
                updatedAtMillis = updatedAtMillis,
            )
            if (changed > 0) {
                MlsJournalMutation.Applied
            } else {
                val existing = dao.find(
                    ownerId = owner,
                    localDeviceId = key.localDeviceId,
                    groupId = key.copyGroupId(),
                    canonicalId = key.canonicalId,
                ).firstOrNull()
                when {
                    existing == null -> MlsJournalMutation.Missing
                    existing.phase == MlsCommitJournalPhase.PROVIDER_APPLIED &&
                        existing.postStateDigest.contentEquals(observedPostStateDigest) ->
                        MlsJournalMutation.Applied
                    else -> MlsJournalMutation.Conflict
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsJournalMutation.Unavailable
        }
    }

    override suspend fun pending(): MlsJournalPending {
        val owner = currentOwner() ?: return MlsJournalPending.Unavailable
        return try {
            MlsJournalPending.Available(dao.all(owner).map { it.entry() })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsJournalPending.Unavailable
        }
    }

    override suspend fun delete(key: MlsCommitJournalKey): MlsJournalMutation {
        val owner = currentOwner() ?: return MlsJournalMutation.Unavailable
        return try {
            val deleted = dao.delete(
                ownerId = owner,
                localDeviceId = key.localDeviceId,
                groupId = key.copyGroupId(),
                canonicalId = key.canonicalId,
            )
            when (deleted) {
                1 -> MlsJournalMutation.Applied
                0 -> MlsJournalMutation.Missing
                else -> MlsJournalMutation.Conflict
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsJournalMutation.Unavailable
        }
    }

    private fun currentOwner(): String? = ownerId()?.takeIf { it.isNotBlank() }

    private fun MlsCommitJournalEntry.entity(owner: String): MlsCommitJournalEntity = MlsCommitJournalEntity(
        ownerId = owner,
        localDeviceId = key.localDeviceId,
        groupId = key.copyGroupId(),
        canonicalId = key.canonicalId,
        conversationId = conversationId,
        eventKind = eventKind,
        epoch = epoch,
        ciphertext = copyCiphertext(),
        authenticatedData = copyAuthenticatedData(),
        contentDigest = copyContentDigest(),
        preStateDigest = copyPreStateDigest(),
        postStateDigest = copyPostStateDigest(),
        phase = phase,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
    )

    private fun MlsCommitJournalEntity.entry(): MlsCommitJournalEntry = MlsCommitJournalEntry(
        key = MlsCommitJournalKey(
            localDeviceId = localDeviceId,
            groupId = groupId,
            canonicalId = canonicalId,
        ),
        conversationId = conversationId,
        eventKind = eventKind,
        epoch = epoch,
        ciphertext = ciphertext,
        authenticatedData = authenticatedData,
        contentDigest = contentDigest,
        preStateDigest = preStateDigest,
        postStateDigest = postStateDigest,
        phase = phase,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
    )

    private fun MlsCommitJournalEntity.samePayload(entry: MlsCommitJournalEntry): Boolean =
        localDeviceId == entry.key.localDeviceId &&
            canonicalId == entry.key.canonicalId &&
            groupId.contentEquals(entry.key.copyGroupId()) &&
            conversationId == entry.conversationId &&
            eventKind == entry.eventKind &&
            epoch == entry.epoch &&
            ciphertext.contentEquals(entry.copyCiphertext()) &&
            authenticatedData.contentEquals(entry.copyAuthenticatedData()) &&
            contentDigest.contentEquals(entry.copyContentDigest()) &&
            preStateDigest.contentEquals(entry.copyPreStateDigest()) &&
            postStateDigest.contentEquals(entry.copyPostStateDigest()) &&
            phase == entry.phase
}
