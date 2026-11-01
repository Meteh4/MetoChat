@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.database.dao.StickerLibraryDao
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.sticker.StickerBackupRepository
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.sticker.StickerFormats
import com.metoly.metochat.core.network.sticker.StickerLibraryBackupRemoteDataSource
import com.metoly.metochat.core.network.sticker.StickerPackBackupDto
import com.metoly.metochat.core.network.sticker.StickerPackItemBackupDto
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reconciles the signed-in user's local sticker library with their private Supabase backup.
 * Local edits remain immediately available offline; every trigger enqueues a last-write-wins
 * reconcile, and a conflated queue means any number of triggers cost at most one waiting run.
 *
 * Triggers (ADR 0012, widened by ADR 0041):
 * - a local pack or sticker mutation,
 * - the signed-in owner or the connection becoming available (startup and reconnection),
 * - the app returning to the foreground, so a second device catches up when it is picked up,
 * - a periodic pull while the app is in the foreground (`pullInterval`), so a device left open
 *   also does — and nothing wakes while the app is in the background.
 *
 * The backup stays asynchronous and private; there is no realtime subscription (ADR 0012 §3).
 * Every local row carries a durable pending flag, cleared only when the cloud accepted it, which
 * is what makes [observeBackupStatus] and the sign-out warning honest across restarts.
 *
 * A reconcile belongs to the account that asked for it: see [synchronizeUnlessOwnerChanges] for
 * how a sign-out or an account switch abandons the pass instead of letting it finish writing.
 */
internal class StickerLibraryBackupSynchronizer(
    private val dao: StickerLibraryDao,
    private val files: LocalFileStore,
    private val remote: StickerLibraryBackupRemoteDataSource,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    liveUpdates: LiveUpdatesRepository,
    applicationScope: CoroutineScope,
    private val pullInterval: Duration = PULL_INTERVAL,
) : StickerBackupRepository {

    private val log = Logger.withTag("StickerLibraryBackup")
    private val mutex = Mutex()
    private val requests = Channel<String>(capacity = Channel.CONFLATED)

    /** `true` after an attempt failed; cleared by the next success. Keeps "delayed" from flickering. */
    private val lastAttemptFailed = MutableStateFlow(false)

    /** Packs and stickers whose backup is behind the local copy, as Room reports it. */
    private val pendingChanges: Flow<Int> = combine(
        dao.observePendingPackCount(),
        dao.observePendingItemCount(),
    ) { packs, items -> packs + items }

    /**
     * The status every screen reads. It is a hot [StateFlow] on purpose: the picker and the
     * sign-out guard observe the same subscription, and the value is already current when a screen
     * appears instead of waiting for a fresh Room query. [StateFlow] also drops equal values, so
     * the [combine] above does not need `distinctUntilChanged`.
     */
    private val status: StateFlow<StickerBackupStatus> =
        combine(pendingChanges, network.isOnline, lastAttemptFailed) { pending, online, failed ->
            stickerBackupStatusOf(
                pendingChanges = pending,
                isOnline = online,
                lastAttemptFailed = failed,
            )
        }.stateIn(
            scope = applicationScope,
            started = SharingStarted.Eagerly,
            initialValue = StickerBackupStatus.UpToDate,
        )

    init {
        applicationScope.launch {
            combine(owner.userId, network.isOnline) { userId, online -> userId.takeIf { online } }
                .distinctUntilChanged()
                .collect { userId ->
                    // A new owner or a new connection deserves a fresh verdict about the backup.
                    lastAttemptFailed.value = false
                    if (userId != null) requests.trySend(userId)
                }
        }
        // A device left open catches up with changes made elsewhere without being touched. The
        // loop lives inside collectLatest, so leaving the foreground cancels the pending delay:
        // a backgrounded app must not wake every interval to do nothing. `isAppInForeground` is a
        // StateFlow, so it already drops equal values; `distinctUntilChanged` on it is deprecated
        // (operator fusion) and would not compile.
        applicationScope.launch {
            liveUpdates.isAppInForeground.collectLatest { inForeground ->
                if (!inForeground) return@collectLatest
                while (true) {
                    delay(pullInterval)
                    if (!mutex.isLocked) requestBackup()
                }
            }
        }
        // A real background -> foreground transition deserves an immediate pull. The first
        // StateFlow emission is just the current state, not a transition: the owner/connection
        // collector above already requests the start-up pass. Replaying an initial `true` here
        // can queue a second network pass while the first one is running.
        applicationScope.launch {
            liveUpdates.isAppInForeground.drop(1).collect { foreground ->
                if (foreground) requestBackup()
            }
        }
        applicationScope.launch {
            for (userId in requests) {
                var retryDelayMillis = INITIAL_RETRY_DELAY_MILLIS
                while (isCurrent(userId)) {
                    if (!synchronizeUnlessOwnerChanges(userId)) break
                    // Back off, but a new request (a manual retry, a reconnection) starts at once.
                    val next = withTimeoutOrNull(retryDelayMillis.milliseconds) { requests.receive() }
                    if (next != null && next != userId && isCurrent(next)) requests.trySend(next)
                    retryDelayMillis = (retryDelayMillis * 2).coerceAtMost(MAX_RETRY_DELAY_MILLIS)
                }
            }
        }
    }

    /**
     * Reports how far the backup is. With nothing pending, a reconcile that is only looking for
     * changes made on other devices is not announced.
     */
    override fun observeBackupStatus(): Flow<StickerBackupStatus> = status

    /**
     * Enqueues a reconcile now: after a local mutation, or when the user asks to retry.
     *
     * A queued request clears the failure verdict at once, because a new attempt is starting: the
     * card turns from "delayed" back into "backing up" on the tap, which is the answer R-FB-1
     * asks for, instead of looking inert until the outcome is known. It is cleared only when the
     * request is actually queued: while offline the honest answer is still "delayed".
     */
    override fun requestBackup() {
        val userId = owner.userId.value?.takeIf { network.isOnline.value } ?: return
        lastAttemptFailed.value = false
        requests.trySend(userId)
    }

    /**
     * Runs one pass, but abandons it as soon as another account signs in: the pass writes rows for
     * [userId]'s library, and the erase that follows a sign-out must not be undone by a pass that
     * was already in flight. Cancellation is what stops it — a suspended call cannot resume — and
     * the writes that were already past their last suspension point re-check [isCurrent].
     *
     * Returns `true` when the attempt failed and is worth retrying. An abandoned pass is not a
     * failure: the account that owned it is gone, so there is nothing left to retry or to warn
     * about, and its request is already out of the queue.
     */
    private suspend fun synchronizeUnlessOwnerChanges(userId: String): Boolean = coroutineScope {
        val pass = async { synchronizeOnce(userId) }
        val ownerChanged = launch {
            owner.userId.first { it != userId }
            pass.cancel()
        }
        try {
            !pass.await()
        } catch (cancellation: CancellationException) {
            // Only the abandoned pass may be swallowed; our own cancellation must travel on.
            currentCoroutineContext().ensureActive()
            false
        } finally {
            ownerChanged.cancel()
        }
    }

    private suspend fun synchronizeOnce(userId: String): Boolean = mutex.withLock {
        if (!isCurrent(userId)) return@withLock true
        try {
            val remotePacks = remote.fetchPacks(userId).associateBy(StickerPackBackupDto::id)
            val mergedPacks = reconcilePacks(userId, remotePacks)
            if (!isCurrent(userId)) return@withLock true

            val remoteItems = remote.fetchItems(userId).associateBy(StickerPackItemBackupDto::id)
            val localItems = dao.getAllItemsForSync().associateBy(StickerPackItemEntity::id)
            reconcileItems(userId, mergedPacks, localItems, remoteItems)
            if (isCurrent(userId)) lastAttemptFailed.value = false
            true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            lastAttemptFailed.value = true
            log.w(error) { "Backing up the sticker library failed; it will retry while this account is online" }
            false
        }
    }

    /** Returns the winning pack rows after persisting them locally and remotely. */
    private suspend fun reconcilePacks(
        userId: String,
        remotePacks: Map<String, StickerPackBackupDto>,
    ): Map<String, StickerPackBackupDto> {
        val localPacks = dao.getAllPacksForSync().associateBy(StickerPackEntity::id)
        val merged = mutableMapOf<String, StickerPackBackupDto>()
        val ids = (localPacks.keys + remotePacks.keys).sorted()

        for (id in ids) {
            if (!isCurrent(userId)) return merged
            val local = localPacks[id]
            val cloud = remotePacks[id]
            when {
                local == null -> cloud?.let { pack ->
                    merged[id] = pack
                    if (!pack.isDeleted) dao.upsertPack(pack.toEntity())
                }
                cloud == null -> {
                    val uploaded = local.toBackup(userId)
                    remote.upsertPack(uploaded)
                    if (!isCurrent(userId)) return merged
                    dao.markPackBackedUp(id)
                    merged[id] = uploaded
                }
                local.preferredTo(cloud) -> {
                    val uploaded = local.toBackup(userId)
                    if (uploaded != cloud) remote.upsertPack(uploaded)
                    if (!isCurrent(userId)) return merged
                    dao.markPackBackedUp(id)
                    merged[id] = uploaded
                }
                else -> {
                    merged[id] = cloud
                    val entity = cloud.toEntity()
                    if (!isCurrent(userId)) return merged
                    if (local != entity) dao.upsertPack(entity)
                    dao.markPackBackedUp(id)
                }
            }
        }
        return merged
    }

    private suspend fun reconcileItems(
        userId: String,
        packs: Map<String, StickerPackBackupDto>,
        localItems: Map<String, StickerPackItemEntity>,
        remoteItems: Map<String, StickerPackItemBackupDto>,
    ) {
        val ids = (localItems.keys + remoteItems.keys).sorted()
        for (id in ids) {
            if (!isCurrent(userId)) return
            var local = localItems[id]
            var cloud = remoteItems[id]

            local?.let { item ->
                val parent = packs[item.packId]
                if (parent?.isDeleted == true && !item.isDeleted) {
                    // A sticker under a deleted pack is deleted with it, as a local change: it stays
                    // pending until the cloud accepted the tombstone, even if the row itself had
                    // already been uploaded before the pack went away.
                    val deletedItem = item.copy(
                        isDeleted = true,
                        updatedAtMillis = maxOf(item.updatedAtMillis, parent.updatedAtMillis),
                        backupPending = true,
                    )
                    local = deletedItem
                    dao.upsertItem(deletedItem)
                }
            }
            cloud?.let { item ->
                val parent = packs[item.packId]
                if (parent?.isDeleted == true && !item.isDeleted) {
                    cloud = item.copy(
                        isDeleted = true,
                        updatedAtMillis = maxOf(item.updatedAtMillis, parent.updatedAtMillis),
                    )
                }
            }

            val currentLocal = local
            val currentCloud = cloud
            when {
                currentLocal == null -> currentCloud?.let { remoteItem ->
                    if (remoteItem.isDeleted) {
                        // Nothing to do and nothing to fetch: a tombstone only reaches the cloud
                        // after the object it names was deleted (see pushLocalItem), so the
                        // storage call would be a request that can only 404.
                        return@let
                    }
                    if (packs[remoteItem.packId]?.isDeleted == true) {
                        // The pack went away elsewhere: its stickers go with it, as tombstones.
                        deleteRemoteObject(userId, remoteItem.storagePath)
                        if (remoteItem != remoteItems[id]) remote.upsertItem(remoteItem)
                    } else if (packs[remoteItem.packId] != null) {
                        restoreItem(userId, remoteItem, null)
                    } else {
                        log.w { "Skipped orphan sticker backup row ${remoteItem.id}" }
                    }
                }
                currentCloud == null -> pushLocalItem(userId, currentLocal, null)
                currentLocal.preferredTo(currentCloud) -> pushLocalItem(userId, currentLocal, currentCloud)
                else -> applyRemoteItem(userId, currentLocal, currentCloud)
            }
        }
    }

    private suspend fun pushLocalItem(
        userId: String,
        original: StickerPackItemEntity,
        cloud: StickerPackItemBackupDto?,
    ) {
        var local = original
        val targetPath = storagePath(userId, local.packId, local.id, local.mimeType)
        if (local.isDeleted) {
            // The object first, then the tombstone: a tombstone in the account means the bytes are
            // gone, which is what lets a later pull ignore it (ADR 0041).
            setOfNotNull(cloud?.storagePath, targetPath).forEach { path -> deleteRemoteObject(userId, path) }
            remote.upsertItem(local.toBackup(userId, targetPath))
            if (!isCurrent(userId)) return
            dao.markItemBackedUp(local.id)
            return
        }

        val bytes = if (files.exists(local.uri)) {
            files.readBytes(local.uri)
        } else {
            // The file was evicted, or this row arrived from another device: the backup's copy is
            // the only one left, so restore it before uploading (nothing is uploaded in this case).
            val backup = cloud?.takeUnless(StickerPackItemBackupDto::isDeleted)
                ?: error("Sticker file ${local.id} is missing locally and in the backup")
            val backupPath = ownedPathOrNull(userId, backup.storagePath) ?: run {
                log.w { "Skipped sticker ${local.id}: its backup path is outside the account's folder" }
                return
            }
            val restoredBytes = remote.downloadSticker(backupPath)
            if (!isCurrent(userId)) return
            if (!restoredBytes.matches(backup.sizeBytes)) {
                log.w { "Skipped sticker ${local.id}: its backup object does not match its metadata" }
                return
            }
            val localUri = writeLocalFile(local.packId, local.id, local.mimeType, restoredBytes)
            if (!isCurrent(userId)) {
                files.delete(localUri)
                return
            }
            local = local.copy(uri = localUri, sizeBytes = restoredBytes.size.toLong())
            dao.upsertItem(local)
            restoredBytes
        }
        if (bytes.isEmpty() || bytes.size > MAX_STICKER_BYTES) {
            log.w { "Skipped sticker ${local.id}: its file has an invalid size" }
            return
        }
        if (local.sizeBytes != bytes.size.toLong()) {
            local = local.copy(sizeBytes = bytes.size.toLong())
            dao.upsertItem(local)
        }
        val backup = local.toBackup(userId, targetPath)
        val assetAlreadyBackedUp = cloud != null &&
            !cloud.isDeleted &&
            cloud.storagePath == targetPath &&
            cloud.mimeType == local.mimeType &&
            cloud.sizeBytes == bytes.size.toLong()
        if (!assetAlreadyBackedUp) remote.uploadSticker(targetPath, bytes, local.mimeType)
        if (backup != cloud) remote.upsertItem(backup)
        cloud?.storagePath?.takeIf { it != targetPath }?.let { deleteRemoteObject(userId, it) }
        if (!isCurrent(userId)) return
        // The row is in the backup now. A failure before this point leaves the flag set, so the
        // next reconcile repeats the (idempotent) upload instead of forgetting it.
        dao.markItemBackedUp(local.id)
    }

    private suspend fun applyRemoteItem(
        userId: String,
        local: StickerPackItemEntity?,
        cloud: StickerPackItemBackupDto,
    ) {
        if (cloud.isDeleted) {
            local?.let { item ->
                val tombstone = item.copy(
                    isDeleted = true,
                    updatedAtMillis = maxOf(item.updatedAtMillis, cloud.updatedAtMillis),
                    backupPending = false,
                )
                if (tombstone == item) return@let
                // The row is new to this device: drop the copy it still holds. The object in the
                // account was already deleted before the tombstone was written.
                if (files.exists(item.uri)) files.delete(item.uri)
                dao.upsertItem(tombstone)
            }
            return
        }
        restoreItem(userId, cloud, local)
    }

    private suspend fun restoreItem(
        userId: String,
        cloud: StickerPackItemBackupDto,
        local: StickerPackItemEntity?,
    ) {
        // A row written by another version of the app can name a format or a size this build does
        // not handle. Skipping it keeps the rest of the library backing up; failing the reconcile
        // would stop every other sticker on this device (see the review's P1-4).
        if (cloud.mimeType !in SUPPORTED_STICKER_TYPES) {
            log.w { "Skipped sticker ${cloud.id}: unsupported MIME type in the backup" }
            return
        }
        if (cloud.sizeBytes !in 1..MAX_STICKER_BYTES.toLong()) {
            log.w { "Skipped sticker ${cloud.id}: its backup row has an invalid size" }
            return
        }
        val targetPath = storagePath(userId, cloud.packId, cloud.id, cloud.mimeType)
        val localMatches = local != null &&
            !local.isDeleted &&
            local.updatedAtMillis == cloud.updatedAtMillis &&
            local.name == cloud.name &&
            local.mimeType == cloud.mimeType &&
            local.sizeBytes == cloud.sizeBytes &&
            local.position == cloud.position &&
            cloud.storagePath == targetPath &&
            files.exists(local.uri)
        if (localMatches) {
            // The copy already equals the cloud's; the flag may be left over from a failed write
            // after the backup accepted the row (or from the 16 → 17 migration).
            if (local.backupPending) dao.markItemBackedUp(cloud.id)
            return
        }

        val objectPath = ownedPathOrNull(userId, cloud.storagePath) ?: run {
            log.w { "Skipped sticker ${cloud.id}: its backup path is outside the account's folder" }
            return
        }
        val bytes = remote.downloadSticker(objectPath)
        if (!isCurrent(userId)) return
        if (!bytes.matches(cloud.sizeBytes)) {
            log.w { "Skipped sticker ${cloud.id}: its backup object does not match its metadata" }
            return
        }
        val uri = writeLocalFile(cloud.packId, cloud.id, cloud.mimeType, bytes)
        if (!isCurrent(userId)) {
            files.delete(uri)
            return
        }
        dao.upsertItem(cloud.toEntity(uri))
        local?.takeIf { it.uri != uri && files.exists(it.uri) }?.let { files.delete(it.uri) }
        if (cloud.storagePath != targetPath) {
            // The row names a path outside this device's scheme: move the object to the canonical
            // one, or every future reconcile would download the same bytes again.
            remote.uploadSticker(targetPath, bytes, cloud.mimeType)
            remote.upsertItem(cloud.copy(storagePath = targetPath))
            deleteRemoteObject(userId, cloud.storagePath)
        }
    }

    /**
     * Deletes an object of the account's sticker folder. Tombstones written elsewhere may carry no
     * path at all, and a row may name a path outside this account: neither can be turned into a
     * request, and failing the whole reconcile over one malformed row would stop every other
     * sticker from being backed up. Both are logged and skipped.
     */
    private suspend fun deleteRemoteObject(userId: String, path: String) {
        val owned = ownedPathOrNull(userId, path) ?: return
        remote.deleteSticker(owned)
    }

    private suspend fun writeLocalFile(packId: String, itemId: String, mimeType: String, bytes: ByteArray): String {
        val fileName = "$itemId.${extensionFor(mimeType)}"
        val directory = files.child(files.stickerLibraryDirectory(), packId)
        val uri = files.child(directory, fileName)
        if (files.exists(uri)) files.delete(uri)
        return files.write(directory, fileName, bytes)
    }

    private fun storagePath(userId: String, packId: String, itemId: String, mimeType: String): String =
        "$userId/$packId/$itemId.${extensionFor(mimeType)}"

    /**
     * The path, if it names an object inside the account's folder (`userId/packId/file.ext`);
     * `null` otherwise. The check is a predicate rather than a `require` because it guards data
     * written by other clients: one bad row must not fail the reconcile for every other sticker.
     */
    private fun ownedPathOrNull(userId: String, path: String): String? =
        path.takeIf { it.startsWith("$userId/") && it.count { character -> character == '/' } == 2 && ".." !in it }

    /** Whether downloaded bytes are a plausible sticker of [expectedSize], not a truncated object. */
    private fun ByteArray.matches(expectedSize: Long): Boolean =
        isNotEmpty() && size <= MAX_STICKER_BYTES && size.toLong() == expectedSize

    private fun extensionFor(mimeType: String): String =
        StickerFormats.extensionFor(mimeType) ?: error("Unsupported sticker MIME type: $mimeType")

    private fun StickerPackEntity.toBackup(userId: String) = StickerPackBackupDto(
        id = id,
        userId = userId,
        name = name,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
    )

    /** A pack the cloud already holds: it is backed up by definition, so its flag starts clear. */
    private fun StickerPackBackupDto.toEntity() = StickerPackEntity(
        id = id,
        name = name,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
        backupPending = false,
    )

    private fun StickerPackEntity.preferredTo(cloud: StickerPackBackupDto): Boolean =
        shouldPreferLocalStickerBackup(updatedAtMillis, isDeleted, cloud.updatedAtMillis, cloud.isDeleted)

    private fun StickerPackItemEntity.preferredTo(cloud: StickerPackItemBackupDto): Boolean =
        shouldPreferLocalStickerBackup(updatedAtMillis, isDeleted, cloud.updatedAtMillis, cloud.isDeleted)

    private fun StickerPackItemEntity.toBackup(
        userId: String,
        path: String = storagePath(userId, packId, id, mimeType),
    ) = StickerPackItemBackupDto(
            id = id,
            userId = userId,
            packId = packId,
            name = name,
            storagePath = path,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            position = position,
            updatedAtMillis = updatedAtMillis,
            isDeleted = isDeleted,
        )

    /** A sticker the cloud already holds: it is backed up by definition, so its flag starts clear. */
    private fun StickerPackItemBackupDto.toEntity(uri: String) = StickerPackItemEntity(
        id = id,
        packId = packId,
        name = name,
        uri = uri,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        position = position,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
        backupPending = false,
    )

    private fun isCurrent(userId: String): Boolean = owner.userId.value == userId && network.isOnline.value

    private companion object {
        const val MAX_STICKER_BYTES = StickerFormats.MAX_BYTES
        const val INITIAL_RETRY_DELAY_MILLIS = 2_000L
        const val MAX_RETRY_DELAY_MILLIS = 30_000L

        /** How often an open app checks the account's backup for changes made elsewhere (ADR 0041). */
        val PULL_INTERVAL: Duration = 5.minutes

        val SUPPORTED_STICKER_TYPES = StickerFormats.MIME_TYPES
    }
}
