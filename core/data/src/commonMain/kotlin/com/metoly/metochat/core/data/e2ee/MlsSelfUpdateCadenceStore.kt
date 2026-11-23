@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    suspend fun requestImmediate(deviceId: String, conversationId: String): Boolean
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

    override suspend fun requestImmediate(deviceId: String, conversationId: String): Boolean =
        mutate(deviceId, conversationId) { it.copy(immediate = true) }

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
                        decoded.conversations.all {
                            valid(it.conversationId) && (it.lastAcceptedAtMillis == null || it.lastAcceptedAtMillis >= 0L)
                        }
                    ) Row.Found(decoded) else Row.Unusable
                } finally {
                    bytes.fill(0)
                }
            }
        }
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
    )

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
        val json = Json { ignoreUnknownKeys = false }
    }
}
