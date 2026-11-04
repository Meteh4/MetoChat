@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.MlsHistoryArchiveCipher
import com.metoly.metochat.core.crypto.MlsHistorySealedRecord
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.model.message.HistoryErasureStatus
import com.metoly.metochat.core.network.e2ee.MlsHistoryBackupManifestDto
import com.metoly.metochat.core.network.e2ee.MlsHistoryBackupRecordDto
import com.metoly.metochat.core.network.e2ee.MlsHistoryBackupRemoteDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

/** Versioned plaintext only *inside* the authenticated archive ciphertext. */
@Serializable
private data class ArchivedMlsHistoryRecord(
    val version: Int, val ownerId: String, val nativeRecord: MlsOpenedApplicationMessage,
)

/** AEAD-authenticated, fully uploaded per-chat inventory. Never a server-side plaintext index. */
@Serializable
private data class ArchivedMlsHistoryManifest(
    val version: Int, val ownerId: String, val conversationId: String,
    val messageIds: List<String>,
)

internal class MlsHistoryArchiveUnavailable : Exception("MLS history recovery key or archive unavailable")
internal class MlsHistoryArchiveRejected : Exception("MLS history archive could not be authenticated")

/**
 * Copies only completed, owner-bound native application history. Keychain and the opaque SQL
 * transport remain separate from OpenMLS/SQLCipher; no device state can be restored as a signer.
 * Calling this during foreground reconciliation is best-effort, never permission to send.
 */
internal class MlsHistoryArchiveCoordinator(
    private val native: MlsNativeApplicationStore,
    private val remote: MlsHistoryBackupRemoteDataSource,
    private val keys: MlsHistoryArchiveKeyStore,
    private val owner: LocalDataOwner,
    private val deviceId: () -> String,
    private val cipher: MlsHistoryArchiveCipher = MlsHistoryArchiveCipher(),
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    private val backupLock = Mutex()
    private val pendingLock = Mutex()
    private val pending = mutableSetOf<String>()

    /** A completed source must exist BEFORE a new recovery key may be generated. */
    suspend fun backfill(conversationId: String) {
        val userId = owner.userId.value ?: return
        val task = "$userId/$conversationId"
        // At most one outstanding task per owner/chat, but do not starve a closed chat when
        // the currently open chat is scheduled first on every foreground tick.
        if (!pendingLock.withLock { pending.add(task) }) return
        try { backupLock.withLock { backfillLocked(conversationId, userId) } }
        finally { withContext(NonCancellable) { pendingLock.withLock { pending.remove(task) } } }
    }

    private suspend fun backfillLocked(conversationId: String, expectedOwner: String) {
        val userId = owner.userId.value?.takeIf { it == expectedOwner } ?: return
        if (!native.hasLocalGroup(userId, conversationId)) return
        val installed = deviceId()
        // Run BEFORE returning on an empty visible history: the last local row may have been
        // hidden offline, or a hide may have preceded the first backup set entirely.
        erasePendingHiddenLocked(userId, installed, conversationId)
        requireOwner(userId, installed)
        val first = native.history(userId, conversationId, before = null, limit = PAGE_SIZE)
        val serverKey = remote.keyId(installed)
        requireOwner(userId, installed)
        val previousManifest = remote.manifest(installed, conversationId)
        if (first.isEmpty() && previousManifest == null) return
        // An existing manifest is evidence of an archive even if the relay withholds its key
        // identifier. Never mint a new local recovery key over such an uncertain state.
        val key = recoveryKey(userId, serverKey,
            allowCreate = first.isNotEmpty() && previousManifest == null)
        try {
            // Only a key holder may repair an invalidated manifest. The old ciphertext is
            // authenticated here, but NEVER treated as a recoverable/visible inventory.
            val previousIds = previousManifest?.let {
                openManifest(userId, conversationId, it, key, allowInvalidated = true).messageIds
            }.orEmpty()
            val deletedFromPrevious = previousIds.chunked(PAGE_SIZE).flatMap { batch ->
                val deleted = remote.deletedIds(installed, conversationId, batch)
                if (!batch.containsAll(deleted)) throw MlsHistoryArchiveRejected()
                deleted
            }.toSet()
            val nativeIds = mutableSetOf<String>()
            var cursor: MlsHistoryCursor? = null
            var count = 0
            while (true) {
                requireOwner(userId, installed)
                val records = if (cursor == null) first else native.history(userId, conversationId, cursor, PAGE_SIZE)
                if (records.size > PAGE_SIZE || count + records.size > MAX_RECORDS ||
                    records.map { it.messageId }.distinct().size != records.size
                ) throw MlsHistoryArchiveRejected()
                var previous = cursor
                for (record in records) {
                    val position = MlsHistoryCursor(record.createdAt, record.messageId)
                    if (previous != null && (position.createdAt > previous.createdAt ||
                        position.createdAt == previous.createdAt && position.messageId >= previous.messageId)
                    ) throw MlsHistoryArchiveRejected()
                    if (record.conversationId != conversationId || record.isHidden) throw MlsHistoryArchiveRejected()
                    record.toVisibleMessage(conversationId) // Validate the native v2 inner context.
                    previous = position
                }
                if (records.isEmpty()) break
                cursor = previous
                val batch = records.map { it.messageId }
                val deleted = remote.deletedIds(installed, conversationId, batch)
                if (!batch.containsAll(deleted)) throw MlsHistoryArchiveRejected()
                val active = records.filterNot { it.messageId in deleted }
                if (active.any { !nativeIds.add(it.messageId) }) throw MlsHistoryArchiveRejected()
                val present = if (active.isEmpty()) emptyList() else
                    remote.forIds(installed, conversationId, active.map { it.messageId })
                if (present.size > active.size || present.map { it.messageId }.distinct().size != present.size ||
                    present.any { row -> active.none { it.messageId == row.messageId } }
                ) throw MlsHistoryArchiveRejected()
                val byId = present.associateBy { it.messageId }
                for (record in active) {
                    requireOwner(userId, installed)
                    val old = byId[record.messageId]
                    if (old != null) {
                        val opened = open(userId, conversationId, record.messageId, old, key)
                        if (!sameArchivedContent(record, opened)) throw MlsHistoryArchiveRejected()
                        continue
                    }
                    val payload = json.encodeToString(ArchivedMlsHistoryRecord.serializer(),
                        ArchivedMlsHistoryRecord(1, userId, record.copy(isStarred = false, isHidden = false)))
                        .encodeToByteArray()
                    val sealed = try { cipher.seal(key, userId, conversationId, record.messageId, payload) }
                        finally { payload.fill(0) }
                    val row = MlsHistoryBackupRecordDto(record.messageId, record.createdAt,
                        sealed.nonce, sealed.ciphertext)
                    try {
                        requireOwner(userId, installed)
                        remote.put(installed, conversationId, row, sealed.keyId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        // A lost response cannot be retried with a freshly sealed nonce. An exact
                        // readback is authenticated against the original completed native row.
                        val readback = try { remote.forIds(installed, conversationId, listOf(record.messageId)) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { throw failure }
                        if (readback.isEmpty() && record.messageId in
                            remote.deletedIds(installed, conversationId, listOf(record.messageId))
                        ) {
                            nativeIds.remove(record.messageId) // Another device erased it.
                            continue
                        }
                        if (readback.size != 1 || !sameArchivedContent(record,
                                open(userId, conversationId, record.messageId, readback.single(), key))
                        ) throw failure
                    }
                }
                count += records.size
                if (records.size < PAGE_SIZE) break
                yield()
            }
            val rows = allOpened(userId, installed, conversationId, key)
            val ids = rows.map { it.second.messageId }.sorted()
            if (!ids.containsAll(previousIds.filterNot { it in deletedFromPrevious }) ||
                !ids.containsAll(nativeIds) || remote.manifest(installed, conversationId) != previousManifest
            ) throw MlsHistoryArchiveRejected()
            if (ids.isEmpty() && previousManifest == null) return
            if (ids == previousIds && previousManifest?.invalidatedAt == null) return
            val manifest = sealManifest(userId, conversationId, ids, key)
            try {
                requireOwner(userId, installed)
                remote.putManifest(installed, conversationId, previousManifest?.manifestId, manifest)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Lost CAS reply: do not create a different manifest nonce over an uncertain write.
                val readback = try { remote.manifest(installed, conversationId) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { throw failure }
                if (readback != manifest) throw failure
            }
        } finally { key.fill(0) }
    }

    /** Called after native hide commits; any network failure leaves the SQLCipher hide intact
     * for the next foreground pass. The UI must not claim cross-device erasure until confirmed. */
    suspend fun eraseHidden(
        conversationId: String, messageIds: List<String>, expectedOwnerId: String? = null,
    ) {
        val userId = owner.userId.value ?: throw MlsHistoryArchiveUnavailable()
        if (expectedOwnerId != null && userId != expectedOwnerId) {
            throw CancellationException("MLS history erasure owner changed")
        }
        require(messageIds.size in 1..PAGE_SIZE && messageIds.distinct().size == messageIds.size)
        backupLock.withLock {
            val installed = deviceId()
            for (id in messageIds) {
                requireOwner(userId, installed)
                val opened = native.authenticatedRecord(userId, conversationId, id)
                if (opened?.isHidden != true || opened.conversationId != conversationId) {
                    throw MlsHistoryArchiveRejected()
                }
            }
            eraseIdsLocked(userId, installed, conversationId, messageIds)
        }
    }

    /** Read the CURRENT server's tombstones for this installation's native hidden history.
     * Offline means unconfirmed, even when an earlier online check succeeded. Do not infer
     * confirmation from a UI cache, a deletion attempt or an unchanged/invalid manifest. */
    suspend fun erasureStatus(conversationId: String, online: Boolean): HistoryErasureStatus {
        val userId = owner.userId.value ?: return HistoryErasureStatus.Unavailable
        return backupLock.withLock {
            if (owner.userId.value != userId) return@withLock HistoryErasureStatus.Unavailable
            if (!native.hasLocalGroup(userId, conversationId)) {
                return@withLock if (owner.userId.value == userId) HistoryErasureStatus.NotApplicable
                    else HistoryErasureStatus.Unavailable
            }
            var cursor: MlsHistoryCursor? = null
            var seen = 0
            var installed: String? = null
            while (true) {
                if (owner.userId.value != userId) return@withLock HistoryErasureStatus.Unavailable
                val page = native.hiddenHistory(userId, conversationId, cursor, PAGE_SIZE)
                if (page.size > PAGE_SIZE || seen + page.size > MAX_RECORDS) {
                    return@withLock HistoryErasureStatus.Pending // Never truncate a confirmation.
                }
                if (page.isEmpty()) {
                    if (owner.userId.value != userId) return@withLock HistoryErasureStatus.Unavailable
                    if (seen == 0) return@withLock HistoryErasureStatus.NotApplicable
                    // Only a full final page can reach here with a prior deletion. Recheck
                    // this installation before reporting that deletion as confirmed.
                    requireOwner(userId, checkNotNull(installed))
                    return@withLock HistoryErasureStatus.ServerConfirmed
                }
                // A new chat has no hidden native row to erase. Do not require an installation
                // identifier or a backup RPC just to prove the absence of a deletion request.
                // Once a hide exists, recheck the exact installation before every server read.
                val device = installed ?: deviceId().also { installed = it }
                requireOwner(userId, device)
                if (!online) return@withLock HistoryErasureStatus.Pending
                var previous = cursor
                for (record in page) {
                    val position = MlsHistoryCursor(record.createdAt, record.messageId)
                    if (record.conversationId != conversationId || !record.isHidden ||
                        previous != null && (position.createdAt > previous.createdAt ||
                            position.createdAt == previous.createdAt && position.messageId >= previous.messageId)
                    ) throw MlsHistoryArchiveRejected()
                    record.toVisibleMessage(conversationId)
                    previous = position
                }
                val ids = page.map { it.messageId }
                val deleted = try { remote.deletedIds(device, conversationId, ids) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { return@withLock HistoryErasureStatus.Pending }
                requireOwner(userId, device)
                if (!ids.containsAll(deleted)) throw MlsHistoryArchiveRejected()
                if (deleted.size != ids.size) return@withLock HistoryErasureStatus.Pending
                val remaining = try { remote.forIds(device, conversationId, ids) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { return@withLock HistoryErasureStatus.Pending }
                requireOwner(userId, device)
                if (remaining.isNotEmpty()) return@withLock HistoryErasureStatus.Pending
                seen += page.size
                cursor = previous
                if (page.size < PAGE_SIZE) {
                    requireOwner(userId, device)
                    return@withLock HistoryErasureStatus.ServerConfirmed
                }
                yield()
            }
            @Suppress("UNREACHABLE_CODE")
            HistoryErasureStatus.Unavailable
        }
    }

    /** A bounded cursor over authenticated local hide flags, including after a process restart. */
    private suspend fun erasePendingHiddenLocked(userId: String, installed: String, conversationId: String) {
        var cursor: MlsHistoryCursor? = null
        while (true) {
            requireOwner(userId, installed)
            val page = native.hiddenHistory(userId, conversationId, cursor, PAGE_SIZE)
            if (page.size > PAGE_SIZE) throw MlsHistoryArchiveRejected()
            var previous = cursor
            for (record in page) {
                val position = MlsHistoryCursor(record.createdAt, record.messageId)
                if (record.conversationId != conversationId || !record.isHidden ||
                    previous != null && (position.createdAt > previous.createdAt ||
                        position.createdAt == previous.createdAt && position.messageId >= previous.messageId)
                ) throw MlsHistoryArchiveRejected()
                record.toVisibleMessage(conversationId)
                previous = position
            }
            if (page.isEmpty()) return
            eraseIdsLocked(userId, installed, conversationId, page.map { it.messageId })
            cursor = previous
            if (page.size < PAGE_SIZE) return
            yield()
        }
    }

    private suspend fun sealManifest(
        userId: String, conversationId: String, ids: List<String>, key: ByteArray,
    ): MlsHistoryBackupManifestDto {
        if (ids.size > MAX_RECORDS || ids != ids.distinct().sorted()) throw MlsHistoryArchiveRejected()
        val manifestId = Uuid.random().toString()
        val bytes = json.encodeToString(ArchivedMlsHistoryManifest.serializer(),
            ArchivedMlsHistoryManifest(1, userId, conversationId, ids)).encodeToByteArray()
        val sealed = try { cipher.seal(key, userId, conversationId, manifestId, bytes) }
            finally { bytes.fill(0) }
        return MlsHistoryBackupManifestDto(manifestId, ids.size, sealed.nonce, sealed.ciphertext)
    }

    /** CAS retries handle concurrent backfill; an uncertain reply requires tombstone readback.
     * Missing/wrong archive keys cannot authorize a replacement manifest: SQL invalidates it. */
    private suspend fun eraseIdsLocked(
        userId: String, installed: String, conversationId: String, messageIds: List<String>,
    ) {
        for (attempt in 0 until 3) {
            requireOwner(userId, installed)
            val deleted = remote.deletedIds(installed, conversationId, messageIds)
            requireOwner(userId, installed)
            if (!messageIds.containsAll(deleted)) throw MlsHistoryArchiveRejected()
            val outstanding = messageIds.filterNot { it in deleted }
            if (outstanding.isEmpty()) {
                if (remote.forIds(installed, conversationId, messageIds).isNotEmpty()) {
                    throw MlsHistoryArchiveRejected()
                }
                requireOwner(userId, installed)
                return
            }
            val previous = remote.manifest(installed, conversationId)
            val present = remote.forIds(installed, conversationId, outstanding)
            val presentIds = present.map { it.messageId }
            if (present.size > outstanding.size || presentIds.distinct().size != presentIds.size ||
                !outstanding.containsAll(presentIds)
            ) throw MlsHistoryArchiveRejected()
            var next: MlsHistoryBackupManifestDto? = null
            if (present.isNotEmpty() && previous != null && previous.invalidatedAt == null) {
                val serverKey = remote.keyId(installed)
                if (serverKey != null) try {
                    val key = recoveryKey(userId, serverKey, allowCreate = false)
                    try {
                        val oldIds = openManifest(userId, conversationId, previous, key).messageIds
                        val rows = allOpened(userId, installed, conversationId, key)
                        val allIds = rows.map { it.second.messageId }.sorted()
                        if (allIds.containsAll(oldIds) && allIds.containsAll(presentIds)) {
                            next = sealManifest(userId, conversationId,
                                allIds.filterNot { it in presentIds }, key)
                        }
                    } finally { key.fill(0) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Do not publish an inventory we cannot authenticate. Erase the rows and
                    // invalidate the old manifest in the SAME SQL transaction instead.
                }
            }
            requireOwner(userId, installed) // The signed-in account may change during ANY read.
            val failure = try {
                remote.delete(installed, conversationId, outstanding, previous?.manifestId, next)
                null
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { error }
            requireOwner(userId, installed)
            // Even if an RPC response was lost, read the durable tombstones before treating
            // this batch as complete. A stale CAS is retried with a fresh manifest snapshot.
            val confirmed = try { remote.deletedIds(installed, conversationId, outstanding) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (failure != null) throw failure else throw MlsHistoryArchiveRejected() }
            if (!outstanding.containsAll(confirmed)) throw MlsHistoryArchiveRejected()
            if (confirmed.containsAll(outstanding)) {
                if (remote.forIds(installed, conversationId, outstanding).isNotEmpty()) {
                    throw MlsHistoryArchiveRejected()
                }
                val current = remote.manifest(installed, conversationId)
                if (previous != null && present.isNotEmpty() && current == previous) {
                    throw MlsHistoryArchiveRejected() // Never leave the old valid manifest live.
                }
                if (next != null && current != next && current?.invalidatedAt == null) {
                    throw MlsHistoryArchiveRejected()
                }
                requireOwner(userId, installed)
                return
            }
            if (attempt == 2) throw failure ?: MlsHistoryArchiveRejected()
        }
    }

    /** Null = no committed archive. A missing/wrong key or ONE omitted row fails all. */
    suspend fun recover(conversationId: String): List<MlsOpenedApplicationMessage>? {
        val userId = owner.userId.value ?: throw MlsHistoryArchiveUnavailable()
        val installed = deviceId()
        val serverKey = remote.keyId(installed) ?: return null
        requireOwner(userId, installed)
        val committed = remote.manifest(installed, conversationId) ?: return null
        if (committed.invalidatedAt != null) throw MlsHistoryArchiveRejected()
        val key = recoveryKey(userId, serverKey, allowCreate = false)
        try {
            val expected = openManifest(userId, conversationId, committed, key).messageIds
            val opened = allOpened(userId, installed, conversationId, key)
            if (opened.map { it.second.messageId }.sorted() != expected ||
                remote.manifest(installed, conversationId) != committed
            ) throw MlsHistoryArchiveRejected()
            requireOwner(userId, installed)
            return opened.map { it.second }
        } finally { key.fill(0) }
    }

    private fun openManifest(
        userId: String, conversationId: String, row: MlsHistoryBackupManifestDto, key: ByteArray,
        allowInvalidated: Boolean = false,
    ): ArchivedMlsHistoryManifest {
        if ((!allowInvalidated && row.invalidatedAt != null) ||
            !isUuid(row.manifestId) || row.recordCount !in 0..MAX_RECORDS
        ) {
            throw MlsHistoryArchiveRejected()
        }
        val bytes = cipher.open(key, userId, conversationId, row.manifestId,
            MlsHistorySealedRecord(cipher.keyId(key), row.nonce, row.ciphertext))
            ?: throw MlsHistoryArchiveRejected()
        val manifest = try {
            json.decodeFromString(ArchivedMlsHistoryManifest.serializer(), bytes.decodeToString())
        } catch (_: Exception) { throw MlsHistoryArchiveRejected() }
        finally { bytes.fill(0) }
        if (manifest.version != 1 || manifest.ownerId != userId ||
            manifest.conversationId != conversationId ||
            manifest.messageIds.size != row.recordCount ||
            manifest.messageIds.any { !isUuid(it) } ||
            manifest.messageIds != manifest.messageIds.distinct().sorted()
        ) throw MlsHistoryArchiveRejected()
        return manifest
    }

    private fun isUuid(id: String): Boolean =
        runCatching { Uuid.parse(id).toString() == id }.getOrDefault(false)

    /** Recheck ALL sealed rows, not only the visible 500. A missing action can resurrect text. */
    private suspend fun allOpened(
        userId: String, installed: String, conversationId: String, key: ByteArray,
    ): List<Pair<MlsHistoryBackupRecordDto, MlsOpenedApplicationMessage>> {
        val opened = ArrayList<Pair<MlsHistoryBackupRecordDto, MlsOpenedApplicationMessage>>()
        var cursor: MlsHistoryCursor? = null
        var openedBytes = 0L
        while (true) {
            requireOwner(userId, installed)
            val page = remote.page(installed, conversationId, cursor?.createdAt,
                cursor?.messageId, PAGE_SIZE)
            if (page.size > PAGE_SIZE || opened.size + page.size > MAX_RECORDS) {
                throw MlsHistoryArchiveRejected()
            }
            for (row in page) {
                val position = MlsHistoryCursor(row.sentAt, row.messageId)
                if (cursor != null && (position.createdAt > cursor.createdAt ||
                    position.createdAt == cursor.createdAt && position.messageId >= cursor.messageId)
                ) throw MlsHistoryArchiveRejected()
                val record = open(userId, conversationId, row.messageId, row, key)
                openedBytes += record.content.size
                if (openedBytes > MAX_OPENED_BYTES) throw MlsHistoryArchiveRejected()
                opened += row to record
                cursor = position
            }
            if (page.size < PAGE_SIZE) {
                requireOwner(userId, installed)
                return opened
            }
            yield()
        }
    }

    private suspend fun recoveryKey(userId: String, serverKey: String?, allowCreate: Boolean): ByteArray {
        val present = keys.read(userId)
        val key = if (present == null && allowCreate && serverKey == null) {
            val proposed = cipher.newKey()
            try {
                try { keys.add(userId, proposed) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* A concurrent OS item may already exist; read it. */ }
                keys.read(userId) ?: throw MlsHistoryArchiveUnavailable()
            } finally { proposed.fill(0) }
        } else present ?: throw MlsHistoryArchiveUnavailable()
        if (serverKey != null && cipher.keyId(key) != serverKey) {
            key.fill(0)
            throw MlsHistoryArchiveUnavailable()
        }
        return key
    }

    private fun open(
        userId: String, conversationId: String, messageId: String,
        row: MlsHistoryBackupRecordDto, key: ByteArray,
    ): MlsOpenedApplicationMessage {
        if (row.messageId != messageId) throw MlsHistoryArchiveRejected()
        val bytes = cipher.open(key, userId, conversationId, messageId,
            MlsHistorySealedRecord(cipher.keyId(key), row.nonce, row.ciphertext))
            ?: throw MlsHistoryArchiveRejected()
        val record = try {
            json.decodeFromString(ArchivedMlsHistoryRecord.serializer(), bytes.decodeToString())
        } catch (_: Exception) { throw MlsHistoryArchiveRejected() }
        finally { bytes.fill(0) }
        val nativeRecord = record.nativeRecord
        if (record.version != 1 || record.ownerId != userId ||
            nativeRecord.messageId != messageId || nativeRecord.conversationId != conversationId ||
            nativeRecord.createdAt != row.sentAt || nativeRecord.isHidden || nativeRecord.isStarred ||
            nativeRecord.content.isEmpty()
        ) throw MlsHistoryArchiveRejected()
        try { nativeRecord.toVisibleMessage(conversationId) }
        catch (_: Exception) { throw MlsHistoryArchiveRejected() }
        return nativeRecord
    }

    private fun sameArchivedContent(source: MlsOpenedApplicationMessage, restored: MlsOpenedApplicationMessage): Boolean =
        source.messageId == restored.messageId && source.conversationId == restored.conversationId &&
        source.clientId == restored.clientId && source.senderId == restored.senderId &&
        source.senderDeviceId == restored.senderDeviceId && source.groupId == restored.groupId &&
        source.epoch == restored.epoch && source.createdAt == restored.createdAt &&
        source.deliveryOrder == restored.deliveryOrder &&
        source.senderWasGroupAdmin == restored.senderWasGroupAdmin &&
        source.content.contentEquals(restored.content)

    private fun requireOwner(expected: String, installed: String) {
        if (owner.userId.value != expected || deviceId() != installed) {
            throw CancellationException("MLS history owner or installation changed")
        }
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_RECORDS = 3_000 // Fits one bounded authenticated manifest; never truncate silently.
        const val MAX_OPENED_BYTES = 8_000_000L
    }
}
