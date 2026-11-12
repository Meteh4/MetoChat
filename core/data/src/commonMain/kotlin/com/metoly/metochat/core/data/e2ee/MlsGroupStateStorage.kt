@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * The encrypted record facade for one local MLS group's serialized state (P03-024).
 *
 * The authenticated account is resolved by [MlsStoragePrimitives], never supplied by this API.
 * This facade adds the local device and the opaque serialized MLS GroupId to the protected logical
 * address. It deliberately does not deserialize, cache, or expose OpenMLS group state; the future
 * Rust adapter owns that state and uses this facade through the six primitive operations.
 */
internal class MlsGroupStateStorage(
    private val primitives: MlsStoragePrimitives,
) {

    /** Reads and authenticates the state for the authenticated account/device/group tuple. */
    suspend fun read(localDeviceId: String, groupId: ByteArray): MlsStorageRead {
        val key = MlsGroupStateAddress.key(localDeviceId, groupId)
            ?: return MlsStorageRead.Refused(MlsStorageRefusal.InvalidAddress)
        return primitives.read(LABEL, key)
    }

    /** Seals and atomically replaces the state for the authenticated account/device/group tuple. */
    suspend fun write(localDeviceId: String, groupId: ByteArray, serializedState: ByteArray): MlsStorageMutation {
        val key = MlsGroupStateAddress.key(localDeviceId, groupId)
            ?: return MlsStorageMutation.Refused(MlsStorageRefusal.InvalidAddress)
        return primitives.write(LABEL, key, serializedState)
    }

    /** Hard-deletes the state for the authenticated account/device/group tuple. */
    suspend fun delete(localDeviceId: String, groupId: ByteArray): MlsStorageMutation {
        val key = MlsGroupStateAddress.key(localDeviceId, groupId)
            ?: return MlsStorageMutation.Refused(MlsStorageRefusal.InvalidAddress)
        return primitives.delete(LABEL, key)
    }

    private companion object {
        val LABEL = "GroupState".encodeToByteArray()
    }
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
