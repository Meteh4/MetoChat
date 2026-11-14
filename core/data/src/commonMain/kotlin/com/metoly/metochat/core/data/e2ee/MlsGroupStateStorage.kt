@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.MlsGroupOperationSerializer

/** The outcome of admitting one complete mutable-group operation. */
internal sealed interface MlsGroupOperationResult<out T> {

    data class Completed<T>(val value: T) : MlsGroupOperationResult<T>

    data class Refused(val reason: MlsStorageRefusal) : MlsGroupOperationResult<Nothing>
}

/**
 * The encrypted record facade for one local MLS group's serialized state (P03-024/P03-026).
 *
 * The authenticated account is resolved by [MlsStoragePrimitives], never supplied by this API.
 * This facade adds the local device and the opaque serialized MLS GroupId to the protected logical
 * address. It deliberately does not deserialize, cache, or expose OpenMLS group state; the future
 * Rust adapter owns that state and uses this facade through the six primitive operations.
 *
 * Direct reads/writes/deletes each take the group lock. A future read-modify-write or OpenMLS
 * operation must use [withExclusiveOperation] so its whole mutable-snapshot lifetime, including
 * the state read and replacement write, stays under one keyed admission. The default serializer is
 * process-shared, so separate app workers using separate facade instances still rendezvous on the
 * same account/device/group scope.
 */
internal class MlsGroupStateStorage(
    private val primitives: MlsStoragePrimitives,
    private val operations: MlsGroupOperationSerializer = MlsGroupOperationSerializer.shared,
) {

    /** Reads and authenticates the state for the authenticated account/device/group tuple. */
    suspend fun read(localDeviceId: String, groupId: ByteArray): MlsStorageRead =
        when (val result = withExclusiveOperation(localDeviceId, groupId) { read() }) {
            is MlsGroupOperationResult.Completed -> result.value
            is MlsGroupOperationResult.Refused -> MlsStorageRead.Refused(result.reason)
        }

    /** Seals and atomically replaces the state for the authenticated account/device/group tuple. */
    suspend fun write(
        localDeviceId: String,
        groupId: ByteArray,
        serializedState: ByteArray,
    ): MlsStorageMutation =
        when (val result = withExclusiveOperation(localDeviceId, groupId) { write(serializedState) }) {
            is MlsGroupOperationResult.Completed -> result.value
            is MlsGroupOperationResult.Refused -> MlsStorageMutation.Refused(result.reason)
        }

    /** Hard-deletes the state for the authenticated account/device/group tuple. */
    suspend fun delete(localDeviceId: String, groupId: ByteArray): MlsStorageMutation =
        when (val result = withExclusiveOperation(localDeviceId, groupId) { delete() }) {
            is MlsGroupOperationResult.Completed -> result.value
            is MlsGroupOperationResult.Refused -> MlsStorageMutation.Refused(result.reason)
        }

    /**
     * Runs one complete mutable group operation under the process-shared per-group lock.
     *
     * The block is the only API that may combine a group-state read with an OpenMLS operation and
     * replacement write. It must keep all state-dependent work inside this block; acquiring the
     * lock separately for a read and a later write would reintroduce the race this task prevents.
     */
    suspend fun <T> withExclusiveOperation(
        localDeviceId: String,
        groupId: ByteArray,
        operation: suspend MlsGroupStateAccess.() -> T,
    ): MlsGroupOperationResult<T> {
        val key = MlsGroupStateAddress.key(localDeviceId, groupId)
            ?: return MlsGroupOperationResult.Refused(MlsStorageRefusal.InvalidAddress)
        val access = MlsGroupStateAccess(
            primitives = primitives,
            key = key,
            label = LABEL,
        )
        return MlsGroupOperationResult.Completed(
            operations.withOpaqueGroup(localDeviceId, groupId) {
                operation(access)
            },
        )
    }

    private companion object {
        val LABEL = "GroupState".encodeToByteArray()
    }
}

/**
 * The storage operations available while [MlsGroupStateStorage.withExclusiveOperation] owns the
 * group admission. These calls intentionally do not acquire the lock again.
 */
internal class MlsGroupStateAccess internal constructor(
    private val primitives: MlsStoragePrimitives,
    private val key: ByteArray,
    private val label: ByteArray,
) {

    suspend fun read(): MlsStorageRead = primitives.read(label, key)

    suspend fun write(serializedState: ByteArray): MlsStorageMutation =
        primitives.write(label, key, serializedState)

    /**
     * Replaces the protected row without opening another transaction. Only a concrete atomic
     * store may call this while its caller already owns [com.metoly.metochat.core.database.LocalTransactions.write].
     */
    internal suspend fun writeWithinTransaction(serializedState: ByteArray): MlsStorageMutation =
        primitives.writeWithinTransaction(label, key, serializedState)

    suspend fun delete(): MlsStorageMutation = primitives.delete(label, key)
}

/** Binary-safe logical address for one account-owned, device-owned MLS group state record. */
internal object MlsGroupStateAddress {

    private const val FORMAT_VERSION: Byte = 1
    private const val MAX_DEVICE_ID_BYTES = 128
    private const val MIN_GROUP_ID_BYTES = 1
    private const val MAX_GROUP_ID_BYTES = 255

    /**
     * Encodes `<address-version><device-id-length><device-id><group-id-length><group-id>`.
     *
     * The device id is UTF-8 application identity data; the GroupId remains opaque bytes. Length
     * framing prevents delimiter, NUL, Unicode-normalisation, and concatenation ambiguities before
     * the primitive layer canonicalizes the complete key as hexadecimal and authenticates it in AAD.
     */
    fun key(localDeviceId: String, groupId: ByteArray): ByteArray? {
        val deviceBytes = localDeviceId.encodeToByteArray()
        if (deviceBytes.isEmpty() || deviceBytes.size > MAX_DEVICE_ID_BYTES) return null
        if (groupId.size !in MIN_GROUP_ID_BYTES..MAX_GROUP_ID_BYTES) return null
        return byteArrayOf(FORMAT_VERSION) +
            lengthPrefix(deviceBytes) +
            lengthPrefix(groupId)
    }

    private fun lengthPrefix(bytes: ByteArray): ByteArray =
        byteArrayOf((bytes.size ushr 8).toByte(), bytes.size.toByte()) + bytes
}
