@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.metochat_mls_core.MlsNativeReceiveResult

/**
 * Android adapter for the staged UniFFI OpenMLS receive processor.
 *
 * The processor is retained only for the prepare/commit pair and is invalidated when the
 * authenticated owner or owner generation changes. All native calls run on the bounded IO dispatcher because the
 * provider callback synchronously enters Room/vault code. A binding, callback, owner, or native
 * error returns a refusal; it never becomes an empty provider or a plaintext fallback.
 */
internal class AndroidMlsNativeReceiveAdapter(
    private val factory: AndroidMlsProviderStateReaderFactory,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher,
) : MlsNativeReceiveAdapter {

    private var processor: BoundProcessor? = null
    /** Maps a detached candidate back to the exact owner/device processor that created it. */
    private val preparedOperations = mutableMapOf<String, BoundProcessor>()
    private val operationMutex = Mutex()

    override suspend fun prepare(
        localDeviceId: String,
        groupId: ByteArray,
        serializedMessage: ByteArray,
    ): MlsNativeReceiveCandidate? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            val generation = owner.generation.value
            val current = processor
            val bound = if (
                current?.ownerId == ownerId &&
                current.deviceId == localDeviceId &&
                current.generation == generation
            ) {
                current
            } else {
                // Never retain an owner-A processor while constructing owner B's callback. A pending
                // owner-A operation is intentionally abandoned and remains recoverable only through
                // its durable journal/fence. Dropping the native object also drops its unflushed
                // staged provider view; the durable pre-fence remains the recovery source of truth.
                processor = null
                preparedOperations.clear()
                factory.openNativeReceiveProcessor(ownerId, localDeviceId)?.let {
                    BoundProcessor(ownerId, generation, localDeviceId, it).also { next -> processor = next }
                }
            } ?: return@withLock null

            var nativeResult: MlsNativeReceiveResult? = null
            try {
                val result = bound.processor.prepareApplicationMessage(
                    localDeviceId,
                    groupId.copyOf(),
                    serializedMessage.copyOf(),
                ).also { nativeResult = it }
                // UniFFI record fields are mutable JVM arrays. Detach explicitly at the FFI
                // boundary, before the generated result is wiped in finally; the candidate also
                // owns its own defensive copies for callers outside this adapter.
                val candidate = MlsNativeReceiveCandidate(
                    operationId = result.operationId,
                    plaintext = result.plaintext.copyOf(),
                    authenticatedData = result.authenticatedData.copyOf(),
                    epoch = result.epoch,
                    serializedGroupState = result.serializedGroupState.copyOf(),
                    preStateDigest = result.preStateDigest.copyOf(),
                    postStateDigest = result.postStateDigest.copyOf(),
                    contentDigest = result.contentDigest.copyOf(),
                )
                preparedOperations[candidate.operationId] = bound
                candidate
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // If detaching the result failed after native preparation, remove that native
                // reservation while the bound callback is still available. If the discard itself
                // fails, the durable pre-fence/journal recovery path remains authoritative.
                nativeResult?.let { result ->
                    try {
                        bound.processor.discardApplicationMessage(result.operationId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        // The durable pre-fence/journal remains the recovery source of truth.
                    }
                }
                null
            } finally {
                // The candidate owns copies; clear the generated-record buffers as soon as the
                // FFI return object has been detached from them. MlsNativeReceiveCandidate copies
                // every byte field, including authenticatedData.
                nativeResult?.let { result ->
                    result.plaintext.fill(0)
                    result.authenticatedData.fill(0)
                    result.serializedGroupState.fill(0)
                    result.preStateDigest.fill(0)
                    result.postStateDigest.fill(0)
                    result.contentDigest.fill(0)
                }
            }
        }
    }

    override suspend fun deletePastEpochSecrets(localDeviceId: String, groupId: ByteArray): Boolean =
        withContext(ioDispatcher) {
            operationMutex.withLock {
                val ownerId = owner.userId.value ?: return@withLock false
                val generation = owner.generation.value
                val bound = processor?.takeIf {
                    it.ownerId == ownerId &&
                        it.deviceId == localDeviceId &&
                        it.generation == generation
                } ?: run {
                    processor = null
                    preparedOperations.clear()
                    factory.openNativeReceiveProcessor(ownerId, localDeviceId)?.let {
                        BoundProcessor(ownerId, generation, localDeviceId, it).also { next -> processor = next }
                    }
                } ?: return@withLock false
                if (!isCurrentBinding(bound)) return@withLock false
                val nativeGroupId = groupId.copyOf()
                try {
                    bound.processor.deletePastEpochSecrets(localDeviceId, nativeGroupId)
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    false
                } finally {
                    nativeGroupId.fill(0)
                }
            }
        }

    override suspend fun deleteGroupState(localDeviceId: String, groupId: ByteArray): Boolean =
        withContext(ioDispatcher) {
            operationMutex.withLock {
                val ownerId = owner.userId.value ?: return@withLock false
                val generation = owner.generation.value
                val bound = processor?.takeIf {
                    it.ownerId == ownerId &&
                        it.deviceId == localDeviceId &&
                        it.generation == generation
                } ?: run {
                    processor = null
                    preparedOperations.clear()
                    factory.openNativeReceiveProcessor(ownerId, localDeviceId)?.let {
                        BoundProcessor(ownerId, generation, localDeviceId, it).also { next -> processor = next }
                    }
                } ?: return@withLock false
                if (!isCurrentBinding(bound)) return@withLock false
                val nativeGroupId = groupId.copyOf()
                try {
                    bound.processor.deleteGroupState(localDeviceId, nativeGroupId)
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    false
                } finally {
                    nativeGroupId.fill(0)
                }
            }
        }

    override suspend fun commit(operationId: String): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            val bound = preparedOperations[operationId] ?: return@withLock false
            // A processor replaced after an owner/device transition cannot commit into the new
            // namespace. Leave the operation unclaimed so the durable journal can be recovered when
            // its original owner/device is available again.
            if (!isCurrentBinding(bound)) return@withLock false
            try {
                bound.processor.commitApplicationMessage(operationId)
                preparedOperations.remove(operationId)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // The outcome can be partial even on failure. The matching native source retains
                // the operation and refuses replay/discard after a commit attempt; this requires a
                // rebuilt platform library. Restart and cross-processor safety remain unresolved.
                false
            }
        }
    }

    override suspend fun discard(operationId: String): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            val bound = preparedOperations[operationId] ?: return@withLock false
            if (!isCurrentBinding(bound)) return@withLock false
            try {
                bound.processor.discardApplicationMessage(operationId)
                preparedOperations.remove(operationId)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun isCurrentBinding(bound: BoundProcessor): Boolean =
        processor === bound &&
            owner.userId.value == bound.ownerId &&
            owner.generation.value == bound.generation &&
            runCatching { identity.deviceInfo().deviceId == bound.deviceId }.getOrDefault(false)

    private data class BoundProcessor(
        val ownerId: String,
        val generation: Long,
        val deviceId: String,
        val processor: uniffi.metochat_mls_core.MlsNativeReceiveProcessor,
    )
}
