@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.conversation.ConversationId
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Process-scoped keyed serialization for mutable MLS group snapshots.
 *
 * Every worker in the app must use the shared instance (the default used by
 * [SerializedMlsConversationAdapter]). A different group key gets a different mutex, so unrelated
 * groups can make progress concurrently. The registry counts both the current holder and queued
 * waiters and removes an entry only after the last operation leaves; a late waiter can therefore
 * never be separated onto a new mutex. This is an application-process boundary, not a multi-process
 * OS lock or a substitute for the durable Room transaction around a committed state change.
 */
public class MlsGroupOperationSerializer public constructor() {

    private val registryMutex = Mutex()
    private val entries = mutableMapOf<String, Entry>()

    /** Serializes all operations addressed by one stable application group reference. */
    public suspend fun <T> withGroup(
        group: MlsGroupRef,
        operation: suspend () -> T,
    ): T = withKey(frame("group") + frame(group.value), operation)

    /**
     * Serializes group creation/join for one account/device/conversation scope before a group
     * reference exists. The account and device are part of the key to avoid coupling two owners'
     * workers merely because they use the same conversation identifier in a test or restored cache.
     */
    public suspend fun <T> withConversation(
        identity: MlsLocalIdentity,
        conversationId: ConversationId,
        operation: suspend () -> T,
    ): T = withKey(
        frame("conversation") +
            frame(identity.accountId.value) +
            frame(identity.deviceId) +
            frame(conversationId.value),
        operation,
    )

    /**
     * Serializes a storage-backed group scope whose GroupId is still opaque binary data.
     * [localDeviceId] and [groupId] use length framing; no delimiter or text decoding is used.
     */
    public suspend fun <T> withOpaqueGroup(
        localDeviceId: String,
        groupId: ByteArray,
        operation: suspend () -> T,
    ): T = withKey(
        frame("opaque-group") + frame(localDeviceId) + frame(groupId),
        operation,
    )

    private suspend fun <T> withKey(keyBytes: ByteArray, operation: suspend () -> T): T {
        val key = keyBytes.toCanonicalHex()
        val entry = registryMutex.withLock {
            entries.getOrPut(key) { Entry() }.also { it.users++ }
        }
        return try {
            entry.mutex.withLock { operation() }
        } finally {
            // A cancelled worker still has to remove its registry reference. Otherwise a cancelled
            // holder or waiter can strand the key forever and future workers will wait on an entry
            // that no longer has an owner.
            withContext(NonCancellable) {
                registryMutex.withLock {
                    check(entry.users > 0) { "MLS operation registry underflow" }
                    entry.users--
                    if (entry.users == 0) entries.remove(key)
                }
            }
        }
    }

    private class Entry {
        val mutex: Mutex = Mutex()
        var users: Int = 0
    }

    public companion object {
        /** The default is shared by all adapter wrappers and data-layer group-state facades. */
        private val SHARED: MlsGroupOperationSerializer = MlsGroupOperationSerializer()

        /** Shared process-local registry used by production wrappers unless a test injects its own. */
        public val shared: MlsGroupOperationSerializer
            get() = SHARED

        private fun frame(value: String): ByteArray = frame(value.encodeToByteArray())

        private fun frame(value: ByteArray): ByteArray {
            val size = value.size
            return byteArrayOf(
                (size ushr 24).toByte(),
                (size ushr 16).toByte(),
                (size ushr 8).toByte(),
                size.toByte(),
            ) + value
        }
    }
}

private fun ByteArray.toCanonicalHex(): String {
    val digits = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@toCanonicalHex) {
            val value = byte.toInt() and 0xff
            append(digits[value ushr 4])
            append(digits[value and 0x0f])
        }
    }
}
