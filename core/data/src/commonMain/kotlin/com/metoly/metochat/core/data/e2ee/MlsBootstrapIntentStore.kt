@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A public, random retry ID, NOT an MLS secret or a trust pin. It has to survive a crash BEFORE
 * the first remote single-use KeyPackage claim. The committed MLS ratchet/Welcome belongs in the
 * separate owner-bound native encrypted store; Room must never contain those protocol secrets.
 */
internal interface MlsBootstrapIntentStore {
    /** Return null rather than overwriting an attempt bound to another owner/device/Welcome. */
    suspend fun reserve(
        ownerId: String, conversationId: String, senderDeviceId: String,
        preparedBootstrapId: String?,
    ): String?

    /** Cold-start activation retries for the current owner/installation, not a list of keys. */
    suspend fun pending(ownerId: String, senderDeviceId: String): List<MlsPendingBootstrap>

    /** Forget only the exact attempt after native and server state both confirm activation. */
    suspend fun complete(
        ownerId: String, conversationId: String, senderDeviceId: String, bootstrapId: String,
    ): Boolean
}

@Serializable
internal data class MlsPendingBootstrap(val conversationId: String, val bootstrapId: String)

@Serializable
internal data class MlsBootstrapIntent(
    val ownerId: String,
    val senderDeviceId: String,
    val bootstrapId: String,
)

internal class RoomMlsBootstrapIntentStore(
    private val metadata: MetadataDao,
    private val transactions: LocalTransactions,
    private val owner: LocalDataOwner,
) : MlsBootstrapIntentStore {
    override suspend fun reserve(
        ownerId: String, conversationId: String, senderDeviceId: String,
        preparedBootstrapId: String?,
    ): String? {
        if (owner.userId.value != ownerId || !canonicalUuid(conversationId) ||
            !DEVICE_ID.matches(senderDeviceId) ||
            preparedBootstrapId != null && !canonicalUuid(preparedBootstrapId)
        ) return null
        // Room's write transaction serializes concurrent creators. An upsert without the
        // read in the same transaction would silently replace a previously claimed ID.
        return transactions.write {
            if (owner.userId.value != ownerId ||
                metadata.get(MetadataEntity.OWNER_USER_ID) != ownerId
            ) return@write null
            val name = PREFIX + conversationId
            val saved = metadata.get(name)?.let { Json.decodeFromString<MlsBootstrapIntent>(it) }
            if (saved != null) {
                if (saved.ownerId != ownerId || saved.senderDeviceId != senderDeviceId ||
                    !canonicalUuid(saved.bootstrapId) ||
                    preparedBootstrapId != null && preparedBootstrapId != saved.bootstrapId
                ) return@write null
                return@write saved.bootstrapId
            }
            val id = preparedBootstrapId ?: Uuid.random().toString()
            metadata.put(MetadataEntity(name, Json.encodeToString(MlsBootstrapIntent(ownerId, senderDeviceId, id))))
            if (owner.userId.value != ownerId) return@write null
            id
        }
    }

    override suspend fun pending(ownerId: String, senderDeviceId: String): List<MlsPendingBootstrap> {
        if (owner.userId.value != ownerId || !DEVICE_ID.matches(senderDeviceId) ||
            metadata.get(MetadataEntity.OWNER_USER_ID) != ownerId
        ) return emptyList()
        // Do not skip malformed rows: a corrupt retry reservation needs recovery, not a fresh
        // claim with a different ID. Values here are only public random retry IDs, never keys.
        val entries = metadata.listByPrefix(PREFIX).map { row ->
            val conversationId = row.name.removePrefix(PREFIX)
            val intent = Json.decodeFromString<MlsBootstrapIntent>(row.value)
            if (!canonicalUuid(conversationId) || !canonicalUuid(intent.bootstrapId) ||
                intent.ownerId != ownerId || !DEVICE_ID.matches(intent.senderDeviceId)
            ) error("Invalid MLS bootstrap intent")
            intent.senderDeviceId to MlsPendingBootstrap(conversationId, intent.bootstrapId)
        }
        if (owner.userId.value != ownerId) return emptyList()
        return entries.filter { it.first == senderDeviceId }.map { it.second }
    }

    override suspend fun complete(
        ownerId: String, conversationId: String, senderDeviceId: String, bootstrapId: String,
    ): Boolean {
        if (owner.userId.value != ownerId || !canonicalUuid(conversationId) ||
            !canonicalUuid(bootstrapId) || !DEVICE_ID.matches(senderDeviceId)
        ) return false
        return transactions.write {
            if (owner.userId.value != ownerId || metadata.get(MetadataEntity.OWNER_USER_ID) != ownerId) {
                return@write false
            }
            val name = PREFIX + conversationId
            val saved = metadata.get(name)?.let { Json.decodeFromString<MlsBootstrapIntent>(it) }
                ?: return@write true // Idempotent post-activation cleanup.
            if (saved.ownerId != ownerId || saved.senderDeviceId != senderDeviceId ||
                saved.bootstrapId != bootstrapId
            ) return@write false
            metadata.delete(name)
            owner.userId.value == ownerId
        }
    }

    private fun canonicalUuid(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)

    private companion object {
        const val PREFIX = "mls:bootstrap:"
        val DEVICE_ID = Regex("^[A-Za-z0-9_-]{8,128}$")
    }
}
