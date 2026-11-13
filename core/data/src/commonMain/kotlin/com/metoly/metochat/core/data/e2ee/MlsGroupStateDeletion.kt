@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.MlsGroupOperationSerializer
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Native boundary for deleting every OpenMLS record belonging to one opaque group. */
internal interface MlsGroupStateDeletionAdapter {
    suspend fun deleteGroupState(localDeviceId: String, groupId: ByteArray): Boolean
}

/** Targets without the native OpenMLS adapter remain fail-closed and do no storage work. */
internal object UnavailableMlsGroupStateDeletionAdapter : MlsGroupStateDeletionAdapter {
    override suspend fun deleteGroupState(localDeviceId: String, groupId: ByteArray): Boolean = false
}

/**
 * Owns the durable negative state used when a group disappears from the authenticated membership
 * view.
 *
 * A Realtime notification and a paged directory response are hints, not authorities that may create
 * or restore local MLS state. This coordinator writes a local tombstone before asking the native
 * adapter to remove the provider-backed group. Later stale snapshots are filtered by
 * [isConversationDeleted] and a native receive for the same GroupId is refused by the adapter's
 * tombstone. The tombstone intentionally survives an adapter miss: failing closed is safer than
 * allowing a removed group to become usable again.
 *
 * The small metadata registry is account-scoped by [LocalDataOwner] and contains only opaque group
 * identifiers encoded as hexadecimal. It lets a revoked current device remove groups that are not
 * in the currently visible page. It is not a secret enumeration and is erased with the account.
 */
internal class MlsGroupStateDeletionCoordinator(
    private val adapter: MlsGroupStateDeletionAdapter,
    private val metadata: MetadataDao,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher,
    private val operations: MlsGroupOperationSerializer = MlsGroupOperationSerializer.shared,
) {

    private val mutex = Mutex()
    private var memoryOwner: String? = null
    private val knownGroups = LinkedHashSet<ByteArrayKey>()
    private val deletedGroups = LinkedHashSet<ByteArrayKey>()
    private val revokedDevices = LinkedHashSet<String>()

    /** Records a group before a native receive/maintenance operation can make it relevant. */
    suspend fun registerGroup(groupId: ByteArray): Boolean {
        val key = boundedKey(groupId) ?: return false
        val ownerId = owner.userId.value ?: return false
        // A revoked installation must not admit a newly observed GroupId merely because the
        // directory started returning it again. Resolve the identity on the IO dispatcher, then
        // check the durable revocation marker while holding the same mutex as registration.
        val localDeviceId = currentLocalDeviceId() ?: return false
        return mutex.withLock {
            if (owner.userId.value != ownerId) return@withLock false
            switchOwnerLocked(ownerId)
            if (isDeviceRevokedLocked(localDeviceId) || isDeletedLocked(key)) return@withLock false
            val persisted = suspendRunCatching {
                metadata.put(MetadataEntity(KNOWN_GROUP_PREFIX + key.hex, TOMBSTONE_SCHEMA))
            }.isSuccess
            if (persisted) knownGroups += key
            persisted
        }
    }

    /** Conversation IDs are the current transport's GroupId projection. */
    suspend fun registerConversation(conversationId: String): Boolean =
        conversationIdToGroupId(conversationId)?.let { registerGroup(it) } ?: false

    /** Whether a group has been durably retired for this account. */
    suspend fun isDeleted(groupId: ByteArray): Boolean {
        val key = boundedKey(groupId) ?: return true
        val ownerId = owner.userId.value ?: return true
        return suspendRunCatching {
            mutex.withLock {
                // The owner can change while the metadata read is suspended. Never answer a
                // question for the previous account from the new owner's receive boundary.
                if (owner.userId.value != ownerId) return@withLock true
                switchOwnerLocked(ownerId)
                isDeletedLocked(key)
            }
        }.getOrDefault(true)
    }

    suspend fun isConversationDeleted(conversationId: String): Boolean =
        conversationIdToGroupId(conversationId)?.let { isDeleted(it) } ?: true

    /**
     * Retires one group. The negative marker is installed before the adapter call, so a stale
     * directory result cannot race a failed/partial provider erase into a usable receive.
     */
    suspend fun deleteGroupState(groupId: ByteArray): Boolean {
        val key = boundedKey(groupId) ?: return false
        val ownerId = owner.userId.value ?: return false
        val tombstoneWritten = mutex.withLock {
            if (owner.userId.value != ownerId) return@withLock false
            switchOwnerLocked(ownerId)
            deletedGroups += key
            knownGroups.remove(key)
            suspendRunCatching {
                metadata.put(MetadataEntity(DELETED_GROUP_PREFIX + key.hex, TOMBSTONE_SCHEMA))
                metadata.get(DELETED_GROUP_PREFIX + key.hex) == TOMBSTONE_SCHEMA
            }.getOrDefault(false)
        }

        val localDeviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        val nativeDeleted = try {
            operations.withOpaqueGroup(localDeviceId, key.bytes) {
                adapter.deleteGroupState(localDeviceId, key.bytes.copyOf())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        // A tombstone without a native delete is an intentional fail-closed state. The caller may
        // retry the physical erase later, but it must not clear this marker merely because the
        // adapter was unavailable.
        return tombstoneWritten && nativeDeleted
    }

    suspend fun deleteConversationGroup(conversationId: String): Boolean =
        conversationIdToGroupId(conversationId)?.let { deleteGroupState(it) } ?: false

    /** Marks the current installation revoked before deleting its known group states. */
    suspend fun revokeDevice(localDeviceId: String): Boolean {
        if (localDeviceId.isBlank()) return false
        val ownerId = owner.userId.value ?: return false
        val revocationWritten = mutex.withLock {
            if (owner.userId.value != ownerId) return@withLock false
            switchOwnerLocked(ownerId)
            revokedDevices += localDeviceId
            suspendRunCatching {
                metadata.put(MetadataEntity(REVOKED_DEVICE_PREFIX + localDeviceId.toHex(), TOMBSTONE_SCHEMA))
                metadata.get(REVOKED_DEVICE_PREFIX + localDeviceId.toHex()) == TOMBSTONE_SCHEMA
            }.getOrDefault(false)
        }
        if (!revocationWritten) return false
        val groups = knownGroupSnapshot(ownerId)
        var allDeleted = true
        for (groupId in groups) {
            if (!deleteGroupState(groupId.bytes)) allDeleted = false
        }
        return allDeleted
    }

    /** A stale active row cannot undo a revocation already observed by this installation. */
    suspend fun isDeviceRevoked(localDeviceId: String): Boolean {
        if (localDeviceId.isBlank()) return true
        val ownerId = owner.userId.value ?: return true
        return suspendRunCatching {
            mutex.withLock {
                // A directory answer for the old owner must never authorize this installation after
                // the local owner flow has moved on. An owner transition is therefore a refusal.
                if (owner.userId.value != ownerId) return@withLock true
                switchOwnerLocked(ownerId)
                isDeviceRevokedLocked(localDeviceId)
            }
        }.getOrDefault(true)
    }

    private suspend fun currentLocalDeviceId(): String? =
        try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
                .takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private suspend fun isDeviceRevokedLocked(localDeviceId: String): Boolean {
        if (localDeviceId in revokedDevices) return true
        val persisted = suspendRunCatching {
            metadata.get(REVOKED_DEVICE_PREFIX + localDeviceId.toHex()) == TOMBSTONE_SCHEMA
        }.getOrDefault(true)
        if (persisted) revokedDevices += localDeviceId
        return persisted
    }

    private suspend fun knownGroupSnapshot(ownerId: String): List<ByteArrayKey> {
        val stored = suspendRunCatching {
            metadata.observeByPrefix(KNOWN_GROUP_PREFIX).first()
                .mapNotNull { row -> row.name.removePrefix(KNOWN_GROUP_PREFIX).decodeHex()?.let(::ByteArrayKey) }
        }.getOrDefault(emptyList())
        return mutex.withLock {
            if (owner.userId.value != ownerId) return@withLock emptyList()
            switchOwnerLocked(ownerId)
            val candidates = (knownGroups + stored).distinctBy { it.hex }
            val live = ArrayList<ByteArrayKey>(candidates.size)
            for (candidate in candidates) {
                // A metadata read refusal is not permission to sweep an unknown group. Keep the
                // candidate fail-closed; a later revocation retry can inspect it again.
                if (!suspendRunCatching { isDeletedLocked(candidate) }.getOrDefault(true)) live += candidate
            }
            live
        }
    }

    private suspend fun isDeletedLocked(key: ByteArrayKey): Boolean {
        if (deletedGroups.contains(key)) return true
        val persisted = metadata.get(DELETED_GROUP_PREFIX + key.hex) == TOMBSTONE_SCHEMA
        if (persisted) {
            deletedGroups += key
            knownGroups.remove(key)
        }
        return persisted
    }

    private fun switchOwnerLocked(ownerId: String) {
        if (memoryOwner == ownerId) return
        memoryOwner = ownerId
        knownGroups.clear()
        deletedGroups.clear()
        revokedDevices.clear()
    }

    private companion object {
        const val KNOWN_GROUP_PREFIX: String = "mls_group_seen:"
        const val DELETED_GROUP_PREFIX: String = "mls_group_deleted:"
        const val REVOKED_DEVICE_PREFIX: String = "mls_device_revoked:"
        const val TOMBSTONE_SCHEMA: String = "v1"
        const val MAX_GROUP_ID_BYTES: Int = 255

        fun boundedKey(bytes: ByteArray): ByteArrayKey? =
            bytes.copyOf().takeIf { it.isNotEmpty() && it.size <= MAX_GROUP_ID_BYTES }?.let(::ByteArrayKey)
    }
}

private fun conversationIdToGroupId(conversationId: String): ByteArray? {
    val bytes = conversationId.encodeToByteArray()
    return bytes.takeIf { conversationId.isNotBlank() && it.size in 1..255 }
}

private class ByteArrayKey(bytes: ByteArray) {
    val bytes: ByteArray = bytes.copyOf()
    val hex: String = bytes.toHex()

    override fun equals(other: Any?): Boolean = other is ByteArrayKey && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()
}

private fun ByteArray.toHex(): String = buildString(size * 2) {
    for (byte in this@toHex) {
        val value = byte.toInt() and 0xff
        append("0123456789abcdef"[value ushr 4])
        append("0123456789abcdef"[value and 0x0f])
    }
}

private fun String.decodeHex(): ByteArray? {
    if (isEmpty() || length % 2 != 0 || any { it !in "0123456789abcdef" }) return null
    return ByteArray(length / 2) { index ->
        val high = "0123456789abcdef".indexOf(this[index * 2])
        val low = "0123456789abcdef".indexOf(this[index * 2 + 1])
        ((high shl 4) or low).toByte()
    }
}

private fun String.toHex(): String = encodeToByteArray().toHex()
