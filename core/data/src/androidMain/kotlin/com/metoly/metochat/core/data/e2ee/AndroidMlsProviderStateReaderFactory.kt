@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.crypto.AndroidMlsCoreRuntime
import com.metoly.metochat.core.crypto.MlsCoreInitializationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import uniffi.metochat_mls_core.MlsRecoveryStateBackend
import uniffi.metochat_mls_core.MlsRecoveryStateException
import uniffi.metochat_mls_core.MlsNativeReceiveProcessor
import uniffi.metochat_mls_core.MlsNativeOutgoingProcessor
import uniffi.metochat_mls_core.MlsRecoveryStateReader
import uniffi.metochat_mls_core.MlsStorageBackendBridge
import uniffi.metochat_mls_core.MlsStorageBridgeException

private const val RECEIVE_FENCE_LABEL: String = "MetoChatReceiveFence"
private const val PROVIDER_STORAGE_VERSION: Byte = 1

private fun providerFenceKey(groupId: ByteArray): ByteArray =
    groupId + byteArrayOf(0, PROVIDER_STORAGE_VERSION)

private fun Throwable.providerDiagnostic(): String =
    javaClass.name.substringAfterLast('.') + (message?.takeIf { it.isNotBlank() }?.let { ": ${it.take(160)}" } ?: "")

private fun scopedStorageKey(deviceId: String, key: ByteArray): ByteArray {
    val device = deviceId.encodeToByteArray()
    require(device.isNotEmpty() && device.size <= 128 && key.size <= (1 shl 20))
    return byteArrayOf(1) +
        byteArrayOf((device.size ushr 8).toByte(), device.size.toByte()) + device +
        byteArrayOf(
            (key.size ushr 24).toByte(),
            (key.size ushr 16).toByte(),
            (key.size ushr 8).toByte(),
            key.size.toByte(),
        ) + key
}

/**
 * Android's owner-bound native provider-state reader.
 *
 * The native object never receives an account id. The callback is constructed for the account that
 * [ownerId] currently authenticates and checks that binding again on every synchronous native call.
 * Its storage operation reads the native receive-fence record through [MlsStoragePrimitives], which
 * resolves the owner, authenticates the protected envelope, and uses the owner/device/group
 * namespace before releasing any bytes to Rust.
 *
 * UniFFI's foreign-trait method is synchronous because OpenMLS's provider API is synchronous. The
 * callback therefore uses a bounded platform IO dispatcher to enter the suspend Room facade. There
 * is no memory/file fallback: a callback, vault, owner, or native initialization failure returns an
 * unavailable reader and leaves startup recovery fenced.
 */
internal class AndroidMlsProviderStateReaderFactory(
    private val primitives: MlsStoragePrimitives,
    private val ownerId: () -> String?,
    private val ioDispatcher: CoroutineDispatcher,
) : MlsProviderStateReaderFactory {

    private val log = Logger.withTag("MlsProviderFactory")

    override suspend fun open(ownerId: String, localDeviceId: String): MlsProviderStateReader? {
        if (ownerId.isBlank() || localDeviceId.isBlank() || this.ownerId() != ownerId) return null
        if (AndroidMlsCoreRuntime.initialize() !is MlsCoreInitializationResult.Ready) return null

        return try {
            val backend = OwnerBoundRecoveryStateBackend(
                boundOwnerId = ownerId,
                boundDeviceId = localDeviceId,
                currentOwnerId = this.ownerId,
                primitives = primitives,
                ioDispatcher = ioDispatcher,
            )
            val nativeReader = MlsRecoveryStateReader(backend)
            AndroidMlsProviderStateReader(
                boundOwnerId = ownerId,
                boundDeviceId = localDeviceId,
                currentOwnerId = this.ownerId,
                nativeReader = nativeReader,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Do not let a native binding mismatch or callback construction failure become an
            // empty journal. The supervisor records ProviderUnavailable and keeps receives fenced.
            null
        }
    }

    /**
     * Constructs the full six-operation backend used by the native OpenMLS provider. Keeping this
     * creation beside the recovery reader makes the owner/device binding identical for both paths;
     * the native receive processor will take ownership of the returned callback when it is wired.
     */
    internal fun openStorageBackend(ownerId: String, localDeviceId: String): MlsStorageBackendBridge? {
        if (ownerId.isBlank() || localDeviceId.isBlank() || this.ownerId() != ownerId) return null
        return OwnerBoundMlsStorageBackend(
            boundOwnerId = ownerId,
            boundDeviceId = localDeviceId,
            currentOwnerId = this.ownerId,
            primitives = primitives,
            ioDispatcher = ioDispatcher,
        )
    }

    /** Opens the staged native processor; its commit method is called only after the Kotlin journal. */
    internal fun openNativeReceiveProcessor(
        ownerId: String,
        localDeviceId: String,
    ): MlsNativeReceiveProcessor? {
        if (AndroidMlsCoreRuntime.initialize() !is MlsCoreInitializationResult.Ready) return null
        return try {
            val backend = openStorageBackend(ownerId, localDeviceId) ?: return null
            MlsNativeReceiveProcessor(backend, localDeviceId)
        } catch (_: Throwable) {
            null
        }
    }

    /** Opens the owner-bound staged native outbound processor over the same protected callback. */
    internal fun openNativeOutgoingProcessor(
        ownerId: String,
        localDeviceId: String,
    ): MlsNativeOutgoingProcessor? {
        if (ownerId.isBlank() || localDeviceId.isBlank() || this.ownerId() != ownerId) {
            log.e {
                "[MLS-DIAG] outgoing processor refused before native construction: " +
                    "ownerBlank=${ownerId.isBlank()} deviceBlank=${localDeviceId.isBlank()} " +
                    "ownerBindingMatches=${this.ownerId() == ownerId}"
            }
            return null
        }
        val initialization = AndroidMlsCoreRuntime.initialize()
        if (initialization !is MlsCoreInitializationResult.Ready) {
            log.e { "[MLS-DIAG] Android MLS core initialization failed: $initialization" }
            return null
        }
        log.i { "[MLS-DIAG] Android MLS core ready abi=${initialization.abiVersion}; opening outgoing processor" }
        return try {
            val backend = openStorageBackend(ownerId, localDeviceId) ?: run {
                log.e { "[MLS-DIAG] outgoing processor refused: storage backend unavailable" }
                return null
            }
            MlsNativeOutgoingProcessor(backend, localDeviceId)
                .also { log.i { "[MLS-DIAG] native outgoing processor constructed" } }
        } catch (error: Throwable) {
            log.e(error) {
                "[MLS-DIAG] native outgoing processor construction failed " +
                    "error=${error.providerDiagnostic()}"
            }
            null
        }
    }
}

/**
 * The foreign callback supplied to Rust. It captures the authenticated owner/device namespace, so
 * the native caller cannot use one reader to select another account or installation.
 */
private class OwnerBoundRecoveryStateBackend(
    private val boundOwnerId: String,
    private val boundDeviceId: String,
    private val currentOwnerId: () -> String?,
    private val primitives: MlsStoragePrimitives,
    private val ioDispatcher: CoroutineDispatcher,
) : MlsRecoveryStateBackend {

    override fun readState(localDeviceId: String, groupId: ByteArray): ByteArray? {
        if (currentOwnerId() != boundOwnerId || localDeviceId != boundDeviceId) {
            throw MlsRecoveryStateException.Unavailable()
        }

        return try {
            runBlocking(ioDispatcher) {
                withTimeout(HOST_CALL_TIMEOUT_MILLIS) {
                    when (
                        val state = primitives.read(
                            RECEIVE_FENCE_LABEL.encodeToByteArray(),
                            scopedStorageKey(boundDeviceId, providerFenceKey(groupId)),
                        )
                    ) {
                        MlsStorageRead.Missing -> null
                        is MlsStorageRead.Value -> state.bytes
                        is MlsStorageRead.Refused -> throw MlsRecoveryStateException.Unavailable()
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: MlsRecoveryStateException) {
            throw failure
        } catch (_: Throwable) {
            // The generated callback maps this typed exception back to Rust's typed error. No
            // Room/vault/owner detail is exposed to native code or logs.
            throw MlsRecoveryStateException.Unavailable()
        }
    }

    private companion object {
        /** Never let a synchronous native callback wait indefinitely on a Room/vault call. */
        const val HOST_CALL_TIMEOUT_MILLIS: Long = 5_000L
    }
}

/**
 * Owner/device-bound implementation of all six OpenMLS storage primitives.
 *
 * OpenMLS's provider keys do not contain the app installation device id, so this adapter frames the
 * bound device into every key before handing it to [MlsStoragePrimitives]. The account is still
 * resolved by the primitive layer itself; this adapter's owner check prevents a callback retained
 * across sign-out from continuing to use the old database owner.
 */
private class OwnerBoundMlsStorageBackend(
    private val boundOwnerId: String,
    private val boundDeviceId: String,
    private val currentOwnerId: () -> String?,
    private val primitives: MlsStoragePrimitives,
    private val ioDispatcher: CoroutineDispatcher,
) : MlsStorageBackendBridge {

    override fun read(label: ByteArray, key: ByteArray): ByteArray? = call(label, key) {
        when (val result = primitives.read(label, scopedKey(key))) {
            MlsStorageRead.Missing -> null
            is MlsStorageRead.Value -> result.bytes
            is MlsStorageRead.Refused -> throw result.toBridgeException()
        }
    }

    override fun readList(label: ByteArray, key: ByteArray): List<ByteArray> = call(label, key) {
        when (val result = primitives.readList(label, scopedKey(key))) {
            MlsStorageListRead.Empty -> emptyList()
            is MlsStorageListRead.Values -> result.bytes.map { it.copyOf() }
            is MlsStorageListRead.Refused -> throw result.toBridgeException()
        }
    }

    override fun write(label: ByteArray, key: ByteArray, value: ByteArray) {
        try {
            call(label, key) {
                when (val result = primitives.write(label, scopedKey(key), value.copyOf())) {
                    MlsStorageMutation.Applied -> Unit
                    is MlsStorageMutation.Refused -> throw result.toBridgeException()
                }
            }
        } finally {
            value.fill(0)
        }
    }

    override fun append(label: ByteArray, key: ByteArray, value: ByteArray) {
        try {
            call(label, key) {
                when (val result = primitives.append(label, scopedKey(key), value.copyOf())) {
                    MlsStorageMutation.Applied -> Unit
                    is MlsStorageMutation.Refused -> throw result.toBridgeException()
                }
            }
        } finally {
            value.fill(0)
        }
    }

    override fun delete(label: ByteArray, key: ByteArray) {
        call(label, key) {
            when (val result = primitives.delete(label, scopedKey(key))) {
                MlsStorageMutation.Applied -> Unit
                is MlsStorageMutation.Refused -> throw result.toBridgeException()
            }
        }
    }

    override fun deleteList(label: ByteArray, key: ByteArray, value: ByteArray) {
        try {
            call(label, key) {
                when (val result = primitives.deleteList(label, scopedKey(key), value.copyOf())) {
                    MlsStorageMutation.Applied -> Unit
                    is MlsStorageMutation.Refused -> throw result.toBridgeException()
                }
            }
        } finally {
            value.fill(0)
        }
    }

    private fun <T> call(label: ByteArray, key: ByteArray, operation: suspend () -> T): T {
        ensureBound(label, key)
        return try {
            runBlocking(ioDispatcher) {
                withTimeout(HOST_CALL_TIMEOUT_MILLIS) { operation() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: MlsStorageBridgeException) {
            throw failure
        } catch (_: Throwable) {
            throw MlsStorageBridgeException.Unavailable()
        }
    }

    private fun ensureBound(label: ByteArray, key: ByteArray) {
        if (currentOwner() != boundOwnerId || label.isEmpty() || key.isEmpty()) {
            throw if (label.isEmpty() || key.isEmpty()) {
                MlsStorageBridgeException.InvalidInput()
            } else {
                MlsStorageBridgeException.Unavailable()
            }
        }
    }

    private fun scopedKey(key: ByteArray): ByteArray = try {
        scopedStorageKey(boundDeviceId, key)
    } catch (_: IllegalArgumentException) {
        throw MlsStorageBridgeException.InvalidInput()
    }

    private fun MlsStorageRead.Refused.toBridgeException(): MlsStorageBridgeException =
        when (reason) {
            MlsStorageRefusal.InvalidAddress -> MlsStorageBridgeException.InvalidInput()
            MlsStorageRefusal.NotAuthenticated,
            MlsStorageRefusal.Unreadable,
            is MlsStorageRefusal.UnknownSchemaGeneration,
            -> MlsStorageBridgeException.Corrupt()
            else -> MlsStorageBridgeException.Unavailable()
        }

    private fun MlsStorageListRead.Refused.toBridgeException(): MlsStorageBridgeException =
        when (reason) {
            MlsStorageRefusal.InvalidAddress -> MlsStorageBridgeException.InvalidInput()
            MlsStorageRefusal.NotAuthenticated,
            MlsStorageRefusal.Unreadable,
            is MlsStorageRefusal.UnknownSchemaGeneration,
            -> MlsStorageBridgeException.Corrupt()
            else -> MlsStorageBridgeException.Unavailable()
        }

    private fun MlsStorageMutation.Refused.toBridgeException(): MlsStorageBridgeException =
        when (reason) {
            MlsStorageRefusal.InvalidAddress -> MlsStorageBridgeException.InvalidInput()
            MlsStorageRefusal.NotAuthenticated,
            MlsStorageRefusal.Unreadable,
            is MlsStorageRefusal.UnknownSchemaGeneration,
            -> MlsStorageBridgeException.Corrupt()
            else -> MlsStorageBridgeException.Unavailable()
        }

    private companion object {
        const val HOST_CALL_TIMEOUT_MILLIS: Long = 5_000L
    }
}

/** Adapts the synchronous native snapshot call to the suspending recovery port. */
private class AndroidMlsProviderStateReader(
    private val boundOwnerId: String,
    private val boundDeviceId: String,
    private val currentOwnerId: () -> String?,
    private val nativeReader: MlsRecoveryStateReader,
) : MlsProviderStateReader {

    override suspend fun checkAvailability(): MlsProviderStateAvailability {
        if (currentOwnerId() != boundOwnerId) return MlsProviderStateAvailability.Unavailable
        return try {
            nativeReader.checkAvailable(boundDeviceId)
            MlsProviderStateAvailability.Available
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            MlsProviderStateAvailability.Unavailable
        }
    }

    override suspend fun read(localDeviceId: String, groupId: ByteArray): MlsProviderStateRead {
        if (currentOwnerId() != boundOwnerId || localDeviceId != boundDeviceId) {
            return MlsProviderStateRead.Unavailable
        }
        return try {
            val snapshot = nativeReader.readState(localDeviceId, groupId.copyOf())
                ?: return MlsProviderStateRead.Missing
            try {
                val serializedState = snapshot.serializedState.copyOf()
                val stateDigest = snapshot.stateDigest.copyOf()
                if (serializedState.isEmpty() || stateDigest.size != STATE_DIGEST_BYTES) {
                    MlsProviderStateRead.Unavailable
                } else {
                    MlsProviderStateRead.Available(serializedState, stateDigest)
                }
            } finally {
                // The recovery result owns detached copies; do not retain the generated record's
                // mutable arrays after the FFI return has been consumed.
                snapshot.serializedState.fill(0)
                snapshot.stateDigest.fill(0)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Native typed errors, callback failures, binding mismatches, and panics all keep the
            // journal blocked. No exception text crosses the recovery boundary.
            MlsProviderStateRead.Unavailable
        }
    }

    private companion object {
        const val STATE_DIGEST_BYTES: Int = 32
    }
}
