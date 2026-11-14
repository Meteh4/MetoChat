@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.metochat_mls_core.MlsNativeOutgoingResult

/**
 * Android owner-bound adapter for the staged UniFFI OpenMLS outbound processor.
 *
 * It mirrors the receive adapter's lifecycle: one callback/processor is bound to one authenticated
 * owner generation and installation, every byte field is copied before the generated result is cleared, and a
 * candidate is discarded only when the Kotlin atomic commit gate refuses it. Native provider writes
 * are never replaced with an in-memory, file, or legacy-ciphertext fallback.
 */
internal class AndroidMlsNativeOutgoingAdapter(
    private val factory: AndroidMlsProviderStateReaderFactory,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher,
) : MlsNativeOutgoingAdapter {

    override val enabled: Boolean = true

    private var processor: BoundProcessor? = null
    private val preparedOperations = mutableMapOf<String, BoundProcessor>()
    private val operationMutex = Mutex()

    override suspend fun prepare(
        accountId: String,
        conversationId: String,
        localDeviceId: String,
        clientMessageId: String,
        groupId: ByteArray,
        plaintext: ByteArray,
    ): MlsNativeOutgoingCandidate? = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock null
            if (ownerId != accountId || localDeviceId.isBlank()) return@withLock null
            val bound = processorFor(ownerId, localDeviceId) ?: return@withLock null
            if (!isCurrentBinding(bound)) return@withLock null

            var nativeResult: MlsNativeOutgoingResult? = null
            val nativeGroupId = groupId.copyOf()
            val nativePlaintext = plaintext.copyOf()
            try {
                val result = bound.processor.prepareApplicationMessage(
                    accountId,
                    conversationId,
                    localDeviceId,
                    clientMessageId,
                    nativeGroupId,
                    nativePlaintext,
                ).also { nativeResult = it }
                // UniFFI record fields are mutable JVM arrays. Detach explicitly at the FFI
                // boundary, before the generated result is wiped in finally; the candidate also
                // owns its own defensive copies for callers outside this adapter.
                val candidate = MlsNativeOutgoingCandidate(
                    operationId = result.operationId,
                    serializedMessage = result.serializedMessage.copyOf(),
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
                nativeResult?.let { result ->
                    try {
                        bound.processor.discardApplicationMessage(result.operationId)
                    } catch (_: Throwable) {
                        // Preserve cancellation; the durable pre-fence remains the recovery source
                        // of truth if the best-effort native discard cannot run.
                    }
                }
                throw cancelled
            } catch (_: Throwable) {
                nativeResult?.let { result ->
                    try {
                        bound.processor.discardApplicationMessage(result.operationId)
                    } catch (_: Throwable) {
                        // The native pre-fence and durable caller boundary remain authoritative.
                    }
                }
                null
            } finally {
                nativeResult?.let { result ->
                    result.serializedMessage.fill(0)
                    result.authenticatedData.fill(0)
                    result.serializedGroupState.fill(0)
                    result.preStateDigest.fill(0)
                    result.postStateDigest.fill(0)
                    result.contentDigest.fill(0)
                }
                nativePlaintext.fill(0)
                nativeGroupId.fill(0)
                plaintext.fill(0)
                groupId.fill(0)
            }
        }
    }

    override suspend fun commit(operationId: String): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            val bound = preparedOperations[operationId] ?: return@withLock false
            if (!isCurrentBinding(bound)) return@withLock false
            try {
                bound.processor.commitApplicationMessage(operationId)
                preparedOperations.remove(operationId)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Native commit retains its staged candidate after a host flush refusal so the
                // caller can retry the exact operation instead of preparing a second MLS message.
                false
            }
        }
    }

    override suspend fun confirmCommitted(
        groupId: ByteArray,
        serializedGroupState: ByteArray,
    ): Boolean = withContext(ioDispatcher) {
        operationMutex.withLock {
            val ownerId = owner.userId.value ?: return@withLock false
            val generation = owner.generation.value
            val deviceId = runCatching { identity.deviceInfo().deviceId }.getOrNull() ?: return@withLock false
            val bound = processor?.takeIf {
                it.ownerId == ownerId && it.deviceId == deviceId && it.generation == generation
            } ?: run {
                processor = null
                preparedOperations.clear()
                factory.openNativeOutgoingProcessor(ownerId, deviceId)?.let {
                    BoundProcessor(ownerId, generation, deviceId, it).also { next -> processor = next }
                }
            } ?: return@withLock false
            if (!isCurrentBinding(bound)) return@withLock false
            val nativeGroupId = groupId.copyOf()
            val nativeState = serializedGroupState.copyOf()
            try {
                bound.processor.confirmApplicationMessage(nativeGroupId, nativeState)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            } finally {
                nativeGroupId.fill(0)
                nativeState.fill(0)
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

    private fun processorFor(ownerId: String, localDeviceId: String): BoundProcessor? {
        val generation = owner.generation.value
        val current = processor
        if (current != null &&
            current.ownerId == ownerId &&
            current.deviceId == localDeviceId &&
            current.generation == generation
        ) return current
        processor = null
        preparedOperations.clear()
        return factory.openNativeOutgoingProcessor(ownerId, localDeviceId)?.let {
            BoundProcessor(ownerId, generation, localDeviceId, it).also { next -> processor = next }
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
        val processor: uniffi.metochat_mls_core.MlsNativeOutgoingProcessor,
    )
}
