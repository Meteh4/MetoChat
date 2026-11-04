@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.MlsHistoryArchiveCipher
import com.metoly.metochat.core.crypto.MlsHistorySealedRecord
import com.metoly.metochat.core.data.local.LocalDataOwner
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
        val first = native.history(userId, conversationId, before = null, limit = PAGE_SIZE)
        if (first.isEmpty() || owner.userId.value != userId) return
        val installed = deviceId()
        val serverKey = remote.keyId(installed)
        if (owner.userId.value != userId || deviceId() != installed) return
        val key = recoveryKey(userId, serverKey, allowCreate = true)
        try {
            val previousManifest = remote.manifest(installed, conversationId)
            val previousIds = previousManifest?.let {
                openManifest(userId, conversationId, it, key).messageIds
            }.orEmpty()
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
                    if (!nativeIds.add(record.messageId)) throw MlsHistoryArchiveRejected()
                    previous = position
                }
                if (records.isEmpty()) break
                cursor = previous
                val present = remote.forIds(installed, conversationId, records.map { it.messageId })
                if (present.size > records.size || present.map { it.messageId }.distinct().size != present.size ||
                    present.any { row -> records.none { it.messageId == row.messageId } }
                ) throw MlsHistoryArchiveRejected()
                val byId = present.associateBy { it.messageId }
                for (record in records) {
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
            if (ids.isEmpty() || !ids.containsAll(previousIds) ||
                !ids.containsAll(nativeIds) || remote.manifest(installed, conversationId) != previousManifest
            ) throw MlsHistoryArchiveRejected()
            if (ids == previousIds) return
            val manifestId = Uuid.random().toString()
            val bytes = json.encodeToString(ArchivedMlsHistoryManifest.serializer(),
                ArchivedMlsHistoryManifest(1, userId, conversationId, ids)).encodeToByteArray()
            val sealed = try { cipher.seal(key, userId, conversationId, manifestId, bytes) }
                finally { bytes.fill(0) }
            val manifest = MlsHistoryBackupManifestDto(manifestId, ids.size,
                sealed.nonce, sealed.ciphertext)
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

    /** Null = no committed archive. A missing/wrong key or ONE omitted row fails all. */
    suspend fun recover(conversationId: String): List<MlsOpenedApplicationMessage>? {
        val userId = owner.userId.value ?: throw MlsHistoryArchiveUnavailable()
        val installed = deviceId()
        val serverKey = remote.keyId(installed) ?: return null
        requireOwner(userId, installed)
        val committed = remote.manifest(installed, conversationId) ?: return null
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
    ): ArchivedMlsHistoryManifest {
        if (!isUuid(row.manifestId) || row.recordCount !in 1..MAX_RECORDS) {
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
