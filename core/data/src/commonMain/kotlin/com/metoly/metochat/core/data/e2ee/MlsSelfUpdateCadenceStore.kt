@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.metoly.metochat.core.domain.device.MlsForkIncident
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persisted schedule facts. The vault authenticates them because changing a due time could suppress rotation. */
internal data class MlsSelfUpdateSchedule(
    val conversationId: String,
    val lastAcceptedAtMillis: Long?,
    val immediate: Boolean,
)

/** Local scheduler metadata; failures never authorize an unverified commit or weaker crypto path. */
internal interface MlsSelfUpdateCadenceStore {
    suspend fun schedules(deviceId: String): List<MlsSelfUpdateSchedule>?
    suspend fun schedule(deviceId: String, conversationId: String): MlsSelfUpdateSchedule?
    suspend fun recordAccepted(deviceId: String, conversationId: String, acceptedAtMillis: Long): Boolean
    /** A previously staged update may predate an immediate security request; do not clear that marker. */
    suspend fun recordPendingAccepted(deviceId: String, conversationId: String, acceptedAtMillis: Long): Boolean = false
    suspend fun requestImmediate(deviceId: String, conversationId: String): Boolean

    /** Persist an authenticated same-epoch disagreement without asserting malicious intent. */
    suspend fun recordForkIncident(
        deviceId: String,
        conversationId: String,
        epoch: Long,
        divergentPeerCount: Int,
        detectedAtMillis: Long,
    ): Boolean = false

    /** Storage primitive only; a later matching echo alone must not authorize incident resolution. */
    suspend fun resolveForkIncidents(deviceId: String, conversationId: String, consistentEpoch: Long): Boolean = false

    /** Null means the protected status could not be read; an empty list means no unresolved incidents. */
    suspend fun forkIncidents(deviceId: String): List<MlsForkIncident>? = null
}

internal object UnavailableMlsSelfUpdateCadenceStore : MlsSelfUpdateCadenceStore {
    override suspend fun schedules(deviceId: String): List<MlsSelfUpdateSchedule>? = null
    override suspend fun schedule(deviceId: String, conversationId: String): MlsSelfUpdateSchedule? = null
    override suspend fun recordAccepted(deviceId: String, conversationId: String, acceptedAtMillis: Long): Boolean = false
    override suspend fun requestImmediate(deviceId: String, conversationId: String): Boolean = false
}

/**
 * Durable, authenticated schedule metadata in the existing protected-secret vault. A timestamp is
 * written only after the lifecycle has verified the exact DS receipt and flushed native OpenMLS state.
 */
internal class ProtectedMlsSelfUpdateCadenceStore(
    private val vault: ProtectedSecretVault,
    private val ownerId: () -> String?,
    private val recordName: suspend (String, String) -> Boolean = { _, _ -> true },
) : MlsSelfUpdateCadenceStore {
    private val mutex = Mutex()

    override suspend fun schedules(deviceId: String): List<MlsSelfUpdateSchedule>? {
        if (!valid(deviceId)) return null
        val owner = currentOwner() ?: return null
        return mutex.withLock {
            when (val row = read(owner, deviceId)) {
                is Row.Found -> row.value.conversations.map { it.toDomain() }
                Row.Missing -> emptyList()
                Row.Unusable -> null
            }
        }
    }

    override suspend fun schedule(deviceId: String, conversationId: String): MlsSelfUpdateSchedule? {
        if (!valid(deviceId) || !valid(conversationId)) return null
        val owner = currentOwner() ?: return null
        return mutex.withLock {
            when (val row = read(owner, deviceId)) {
                is Row.Found -> row.value.conversations
                    .firstOrNull { it.conversationId == conversationId }
                    ?.toDomain()
                Row.Missing, Row.Unusable -> null
            }
        }
    }

    override suspend fun recordAccepted(
        deviceId: String,
        conversationId: String,
        acceptedAtMillis: Long,
    ): Boolean = mutate(deviceId, conversationId) { current ->
        if (acceptedAtMillis < 0L) return@mutate null
        current.copy(lastAcceptedAtMillis = acceptedAtMillis, immediate = false)
    }

    override suspend fun recordPendingAccepted(deviceId: String, conversationId: String, acceptedAtMillis: Long): Boolean =
        mutate(deviceId, conversationId) { current ->
            if (acceptedAtMillis < 0L) return@mutate null
            current.copy(lastAcceptedAtMillis = acceptedAtMillis)
        }

    override suspend fun requestImmediate(deviceId: String, conversationId: String): Boolean =
        mutate(deviceId, conversationId) { it.copy(immediate = true) }

    override suspend fun recordForkIncident(
        deviceId: String,
        conversationId: String,
        epoch: Long,
        divergentPeerCount: Int,
        detectedAtMillis: Long,
    ): Boolean {
        if (epoch <= 0L || divergentPeerCount !in 1..MAX_INCIDENT_PEERS || detectedAtMillis < 0L) return false
        return mutateRecord(deviceId, conversationId) { current ->
            val existing = current.forkIncidents.firstOrNull {
                it.conversationId == conversationId && it.epoch == epoch
            }
            // Never silently evict an unresolved security warning to make room for a newer one.
            // Updating an existing (conversation, epoch) is still allowed at capacity.
            if (existing == null && current.forkIncidents.size >= MAX_INCIDENTS) return@mutateRecord null
            val incident = existing?.copy(
                divergentPeerCount = maxOf(existing.divergentPeerCount, divergentPeerCount),
                detectedAtMillis = minOf(existing.detectedAtMillis, detectedAtMillis),
            ) ?: ForkIncidentDto(conversationId, epoch, divergentPeerCount, detectedAtMillis)
            val incidents = (current.forkIncidents.filterNot {
                it.conversationId == conversationId && it.epoch == epoch
            } + incident).sortedBy { it.detectedAtMillis }
            current.copy(forkIncidents = incidents)
        }
    }

    override suspend fun resolveForkIncidents(
        deviceId: String,
        conversationId: String,
        consistentEpoch: Long,
    ): Boolean {
        if (consistentEpoch <= 0L) return false
        return mutateRecord(deviceId, conversationId) { current ->
            current.copy(
                forkIncidents = current.forkIncidents.filterNot {
                    it.conversationId == conversationId && it.epoch <= consistentEpoch
                },
            )
        }
    }

    override suspend fun forkIncidents(deviceId: String): List<MlsForkIncident>? {
        if (!valid(deviceId)) return null
        val owner = currentOwner() ?: return null
        return mutex.withLock {
            when (val row = read(owner, deviceId)) {
                is Row.Found -> row.value.forkIncidents.map(ForkIncidentDto::toDomain)
                Row.Missing -> emptyList()
                Row.Unusable -> null
            }
        }
    }

    private suspend fun mutateRecord(
        deviceId: String,
        conversationId: String,
        update: (ScheduleRecordDto) -> ScheduleRecordDto?,
    ): Boolean {
        if (!valid(deviceId) || !valid(conversationId)) return false
        val owner = currentOwner() ?: return false
        return mutex.withLock {
            val existing = when (val row = read(owner, deviceId)) {
                Row.Missing -> ScheduleRecordDto(ownerId = owner, deviceId = deviceId)
                is Row.Found -> row.value
                Row.Unusable -> return@withLock false
            }
            val next = update(existing) ?: return@withLock false
            write(owner, deviceId, next)
        }
    }

    private suspend fun mutate(
        deviceId: String,
        conversationId: String,
        update: (ScheduleDto) -> ScheduleDto?,
    ): Boolean {
        if (!valid(deviceId) || !valid(conversationId)) return false
        val owner = currentOwner() ?: return false
        return mutex.withLock {
            val existing = when (val row = read(owner, deviceId)) {
                Row.Missing -> ScheduleRecordDto(ownerId = owner, deviceId = deviceId)
                is Row.Found -> row.value
                Row.Unusable -> return@withLock false
            }
            val current = existing.conversations.firstOrNull { it.conversationId == conversationId }
                ?: ScheduleDto(conversationId = conversationId)
            val next = update(current) ?: return@withLock false
            val conversations = (existing.conversations.filterNot { it.conversationId == conversationId } + next)
                .sortedWith(
                    compareByDescending<ScheduleDto> { it.immediate }
                        .thenByDescending { it.lastAcceptedAtMillis ?: 0L }
                        .thenBy { it.conversationId },
                )
                .take(MAX_CONVERSATIONS)
            if (conversations.none { it.conversationId == conversationId && it == next }) {
                return@withLock false
            }
            // A new higher-priority row must not evict another group's already-durable immediate
            // marker. Existing non-immediate schedules may still be replaced at the bounded limit.
            val retained = conversations.mapTo(mutableSetOf()) { it.conversationId }
            if (existing.conversations.any {
                    it.conversationId != conversationId && it.immediate && it.conversationId !in retained
                }
            ) return@withLock false
            write(owner, deviceId, existing.copy(conversations = conversations))
        }
    }

    private suspend fun read(owner: String, deviceId: String): Row = try {
        when (val stored = vault.read(vaultName(owner, deviceId))) {
            ProtectedSecretRead.Absent -> Row.Missing
            is ProtectedSecretRead.Failed -> Row.Unusable
            is ProtectedSecretRead.Available -> {
                val bytes = stored.material.bytes()
                stored.material.wipe()
                try {
                    val decoded = json.decodeFromString<ScheduleRecordDto>(bytes.decodeToString())
                    if (
                        decoded.ownerId == owner && decoded.deviceId == deviceId &&
                        decoded.conversations.size <= MAX_CONVERSATIONS &&
                        decoded.conversations.map { it.conversationId }.toSet().size == decoded.conversations.size &&
                        decoded.conversations.all {
                            valid(it.conversationId) && (it.lastAcceptedAtMillis == null || it.lastAcceptedAtMillis >= 0L)
                        } &&
                        decoded.forkIncidents.size <= MAX_INCIDENTS &&
                        decoded.forkIncidents.map { it.conversationId to it.epoch }.toSet().size == decoded.forkIncidents.size &&
                        decoded.forkIncidents.all {
                            valid(it.conversationId) && it.epoch > 0L &&
                                it.divergentPeerCount in 1..MAX_INCIDENT_PEERS && it.detectedAtMillis >= 0L
                        }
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

    private suspend fun write(owner: String, deviceId: String, value: ScheduleRecordDto): Boolean {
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

    private fun currentOwner(): String? = ownerId()?.takeIf(::valid)
    private fun vaultName(owner: String, deviceId: String): String = "$VAULT_PREFIX$owner:$deviceId"
    private fun valid(value: String): Boolean =
        value.isNotEmpty() && value.length <= MAX_ID_BYTES && !value.any { it == '/' || it == '\n' || it == '\r' }

    private sealed interface Row {
        data object Missing : Row
        data class Found(val value: ScheduleRecordDto) : Row
        data object Unusable : Row
    }

    @Serializable
    private data class ScheduleRecordDto(
        val ownerId: String,
        val deviceId: String,
        val conversations: List<ScheduleDto> = emptyList(),
        val forkIncidents: List<ForkIncidentDto> = emptyList(),
    )

    @Serializable
    private data class ForkIncidentDto(
        val conversationId: String,
        val epoch: Long,
        val divergentPeerCount: Int,
        val detectedAtMillis: Long,
    ) {
        fun toDomain() = MlsForkIncident(conversationId, epoch, divergentPeerCount, detectedAtMillis)
    }

    @Serializable
    private data class ScheduleDto(
        val conversationId: String,
        val lastAcceptedAtMillis: Long? = null,
        val immediate: Boolean = false,
    ) {
        fun toDomain() = MlsSelfUpdateSchedule(conversationId, lastAcceptedAtMillis, immediate)
    }

    private companion object {
        const val VAULT_PREFIX = "mls-self-update-cadence-v1"
        const val MAX_ID_BYTES = 128
        const val MAX_CONVERSATIONS = 256
        const val MAX_INCIDENTS = 256
        const val MAX_INCIDENT_PEERS = 150
        val json = Json { ignoreUnknownKeys = false }
    }
}
