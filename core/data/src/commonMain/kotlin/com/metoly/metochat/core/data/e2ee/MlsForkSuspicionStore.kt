@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A recorded authenticated same-epoch divergence for one conversation (P04-058). [divergentPeerDevices]
 * feeds the ADR 0078 §2 recovery decision; [recoveryAttemptsStarted] is the durable P04-059 bound,
 * counted when an attempt is reserved so a crash mid-recovery still consumes it.
 */
internal data class MlsForkSuspicion(
    val conversationId: String,
    val epoch: Long,
    val divergentPeerDevices: Set<Pair<String, String>>,
    val recoveryAttemptsStarted: Int = 0,
    // Persisted before invoking a helper. A crash or unknown outcome leaves retry blocked.
    val recoveryInFlight: Boolean = false,
)

internal sealed interface MlsForkSuspicionRead {
    data object None : MlsForkSuspicionRead
    data class Suspected(val suspicion: MlsForkSuspicion) : MlsForkSuspicionRead

    /** The record could not be read or failed authentication; callers treat this as possibly suspected. */
    data object Unavailable : MlsForkSuspicionRead
}

/**
 * Durable fork verdicts. Only [MlsForkRecoveryCoordinator] may call [reserveRecoveryAttempt] and
 * [resolve]: a suspicion is lifted solely by an authorized recovery that reported success.
 */
internal interface MlsForkSuspicionStore {
    suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead

    /** All recorded suspicions for this device, or `null` when the record is unreadable. */
    suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>?

    suspend fun record(deviceId: String, suspicion: MlsForkSuspicion): Boolean

    /**
     * Persists the increment and in-flight barrier together, refusing an existing barrier or [limit].
     * Returns the count (1-based), or `null`; callers must not invoke recovery on `null`. The
     * vault implementation's durability and cross-process behavior must be validated separately.
     */
    suspend fun reserveRecoveryAttempt(deviceId: String, conversationId: String, limit: Int): Int? = null

    /** Clear the in-flight barrier only when no potentially accepting group-commit request was submitted. */
    suspend fun finishUnsubmittedAttempt(deviceId: String, conversationId: String, attempt: Int): Boolean = false

    /** Removes the suspicion after a successful authorized recovery. */
    suspend fun resolve(deviceId: String, conversationId: String): Boolean = false
}

/** Process-lifetime fallback for unwired targets and tests; never reports a suspicion it was not given. */
internal class InMemoryMlsForkSuspicionStore : MlsForkSuspicionStore {
    private val mutex = Mutex()
    private val entries = mutableMapOf<Pair<String, String>, MlsForkSuspicion>()

    override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead =
        mutex.withLock {
            entries[deviceId to conversationId]?.let { MlsForkSuspicionRead.Suspected(it) } ?: MlsForkSuspicionRead.None
        }

    override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion> =
        mutex.withLock { entries.filterKeys { it.first == deviceId }.values.toList() }

    override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion): Boolean =
        mutex.withLock {
            entries.getOrPut(deviceId to suspicion.conversationId) { suspicion }
            true
        }

    override suspend fun reserveRecoveryAttempt(deviceId: String, conversationId: String, limit: Int): Int? =
        mutex.withLock {
            val key = deviceId to conversationId
            val current = entries[key] ?: return@withLock null
            if (current.recoveryInFlight || current.recoveryAttemptsStarted >= limit) return@withLock null
            val next = current.recoveryAttemptsStarted + 1
            entries[key] = current.copy(recoveryAttemptsStarted = next, recoveryInFlight = true)
            next
        }

    override suspend fun finishUnsubmittedAttempt(deviceId: String, conversationId: String, attempt: Int): Boolean =
        mutex.withLock {
            val key = deviceId to conversationId
            val current = entries[key] ?: return@withLock false
            if (!current.recoveryInFlight || current.recoveryAttemptsStarted != attempt) return@withLock false
            entries[key] = current.copy(recoveryInFlight = false)
            true
        }

    override suspend fun resolve(deviceId: String, conversationId: String): Boolean =
        mutex.withLock { entries.remove(deviceId to conversationId) != null }
}

/**
 * Fork verdicts in the protected-secret vault, scoped to owner and device. An unusable record reads
 * as [MlsForkSuspicionRead.Unavailable]; outgoing preparation fails closed on that read. A missing
 * record reads as None: this store cannot distinguish absence from deletion or a failed past write.
 * Other paths are not yet globally fenced by the verdict.
 */
internal class ProtectedMlsForkSuspicionStore(
    private val vault: ProtectedSecretVault,
    private val ownerId: () -> String?,
    private val recordName: suspend (String, String) -> Boolean = { _, _ -> true },
) : MlsForkSuspicionStore {
    private val mutex = Mutex()

    override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead {
        if (!valid(deviceId) || !valid(conversationId)) return MlsForkSuspicionRead.Unavailable
        val owner = currentOwner() ?: return MlsForkSuspicionRead.Unavailable
        return mutex.withLock {
            when (val row = readRow(owner, deviceId)) {
                Row.Missing -> MlsForkSuspicionRead.None
                Row.Unusable -> MlsForkSuspicionRead.Unavailable
                is Row.Found -> row.value.conversations
                    .firstOrNull { it.conversationId == conversationId }
                    ?.let { MlsForkSuspicionRead.Suspected(it.toDomain()) }
                    ?: MlsForkSuspicionRead.None
            }
        }
    }

    override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? {
        if (!valid(deviceId)) return null
        val owner = currentOwner() ?: return null
        return mutex.withLock {
            when (val row = readRow(owner, deviceId)) {
                Row.Missing -> emptyList()
                Row.Unusable -> null
                is Row.Found -> row.value.conversations.map { it.toDomain() }
            }
        }
    }

    override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion): Boolean {
        if (!valid(deviceId) || !suspicion.isStorable()) return false
        val owner = currentOwner() ?: return false
        return mutex.withLock {
            val existing = when (val row = readRow(owner, deviceId)) {
                Row.Missing -> RecordDto(ownerId = owner, deviceId = deviceId)
                is Row.Found -> row.value
                Row.Unusable -> return@withLock false
            }
            // The first verdict is kept: a later divergence on the same conversation adds nothing that
            // recovery needs, and replacing it would let a newer row narrow the recorded peer set.
            if (existing.conversations.any { it.conversationId == suspicion.conversationId }) return@withLock true
            if (existing.conversations.size >= MAX_CONVERSATIONS) return@withLock false
            write(owner, deviceId, existing.copy(conversations = existing.conversations + suspicion.toDto()))
        }
    }

    override suspend fun reserveRecoveryAttempt(deviceId: String, conversationId: String, limit: Int): Int? {
        if (!valid(deviceId) || !valid(conversationId) || limit < 1) return null
        val owner = currentOwner() ?: return null
        return mutex.withLock {
            val existing = (readRow(owner, deviceId) as? Row.Found)?.value ?: return@withLock null
            val current = existing.conversations.firstOrNull { it.conversationId == conversationId }
                ?: return@withLock null
            if ((current.recoveryInFlight ?: (current.recoveryAttemptsStarted > 0)) || current.recoveryAttemptsStarted >= limit) return@withLock null
            val next = current.copy(recoveryAttemptsStarted = current.recoveryAttemptsStarted + 1, recoveryInFlight = true)
            val conversations = existing.conversations.map { if (it.conversationId == conversationId) next else it }
            if (write(owner, deviceId, existing.copy(conversations = conversations))) {
                next.recoveryAttemptsStarted
            } else {
                null
            }
        }
    }

    override suspend fun finishUnsubmittedAttempt(deviceId: String, conversationId: String, attempt: Int): Boolean {
        if (!valid(deviceId) || !valid(conversationId) || attempt < 1) return false
        val owner = currentOwner() ?: return false
        return mutex.withLock {
            val existing = (readRow(owner, deviceId) as? Row.Found)?.value ?: return@withLock false
            val current = existing.conversations.firstOrNull { it.conversationId == conversationId }
                ?: return@withLock false
            if (current.recoveryInFlight != true || current.recoveryAttemptsStarted != attempt) return@withLock false
            val conversations = existing.conversations.map {
                if (it.conversationId == conversationId) it.copy(recoveryInFlight = false) else it
            }
            write(owner, deviceId, existing.copy(conversations = conversations))
        }
    }

    override suspend fun resolve(deviceId: String, conversationId: String): Boolean {
        if (!valid(deviceId) || !valid(conversationId)) return false
        val owner = currentOwner() ?: return false
        return mutex.withLock {
            val existing = (readRow(owner, deviceId) as? Row.Found)?.value ?: return@withLock false
            if (existing.conversations.none { it.conversationId == conversationId }) return@withLock false
            write(
                owner,
                deviceId,
                existing.copy(conversations = existing.conversations.filterNot { it.conversationId == conversationId }),
            )
        }
    }

    private suspend fun readRow(owner: String, deviceId: String): Row = try {
        when (val stored = vault.read(vaultName(owner, deviceId))) {
            ProtectedSecretRead.Absent -> Row.Missing
            is ProtectedSecretRead.Failed -> Row.Unusable
            is ProtectedSecretRead.Available -> {
                val bytes = stored.material.bytes()
                stored.material.wipe()
                try {
                    val decoded = json.decodeFromString<RecordDto>(bytes.decodeToString())
                    if (
                        decoded.ownerId == owner && decoded.deviceId == deviceId &&
                        decoded.conversations.size <= MAX_CONVERSATIONS &&
                        decoded.conversations.map { it.conversationId }.toSet().size == decoded.conversations.size &&
                        decoded.conversations.all { it.toDomain().isStorable() }
                    ) Row.Found(decoded) else Row.Unusable
                } finally {
                    bytes.fill(0)
                }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Row.Unusable
    }

    private suspend fun write(owner: String, deviceId: String, value: RecordDto): Boolean {
        val name = vaultName(owner, deviceId)
        if (!recordName(owner, name)) return false
        val bytes = try {
            json.encodeToString(value).encodeToByteArray()
        } catch (_: Exception) {
            return false
        }
        val material = SecretMaterial(bytes)
        bytes.fill(0)
        return try {
            vault.write(name, material) == ProtectedSecretWrite.Stored
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            material.wipe()
        }
    }

    private fun MlsForkSuspicion.isStorable(): Boolean =
        valid(conversationId) && epoch > 0 && divergentPeerDevices.isNotEmpty() &&
            recoveryAttemptsStarted in 0..MAX_RECORDED_ATTEMPTS &&
            (!recoveryInFlight || recoveryAttemptsStarted > 0) &&
            divergentPeerDevices.size <= MAX_PEERS &&
            divergentPeerDevices.all { (account, device) -> valid(account) && valid(device) }

    private fun currentOwner(): String? = ownerId()?.takeIf(::valid)
    private fun vaultName(owner: String, deviceId: String): String = "$VAULT_PREFIX$owner:$deviceId"
    private fun valid(value: String): Boolean =
        value.isNotEmpty() && value.length <= MAX_ID_BYTES && !value.any { it == '/' || it == '\n' || it == '\r' }

    private sealed interface Row {
        data object Missing : Row
        data class Found(val value: RecordDto) : Row
        data object Unusable : Row
    }

    @Serializable
    private data class RecordDto(
        val ownerId: String,
        val deviceId: String,
        val conversations: List<SuspicionDto> = emptyList(),
    )

    @Serializable
    private data class SuspicionDto(
        val conversationId: String,
        val epoch: Long,
        val divergentPeers: List<PeerDto>,
        val recoveryAttemptsStarted: Int = 0,
        // null means the record predates this barrier: a prior started attempt could have
        // reached the DS, so nonzero legacy counts cannot safely be treated as retryable.
        val recoveryInFlight: Boolean? = null,
    ) {
        fun toDomain() = MlsForkSuspicion(
            conversationId = conversationId,
            epoch = epoch,
            divergentPeerDevices = divergentPeers.mapTo(linkedSetOf()) { it.accountId to it.deviceId },
            recoveryAttemptsStarted = recoveryAttemptsStarted,
            recoveryInFlight = recoveryInFlight ?: (recoveryAttemptsStarted > 0),
        )
    }

    @Serializable
    private data class PeerDto(val accountId: String, val deviceId: String)

    private fun MlsForkSuspicion.toDto() = SuspicionDto(
        conversationId = conversationId,
        epoch = epoch,
        divergentPeers = divergentPeerDevices.map { (account, device) -> PeerDto(account, device) },
        recoveryAttemptsStarted = recoveryAttemptsStarted,
        recoveryInFlight = recoveryInFlight,
    )

    private companion object {
        const val VAULT_PREFIX = "mls-fork-suspicion-v1"
        const val MAX_ID_BYTES = 128
        const val MAX_CONVERSATIONS = 256
        const val MAX_PEERS = 256
        const val MAX_RECORDED_ATTEMPTS = 16
        val json = Json { ignoreUnknownKeys = false }
    }
}
