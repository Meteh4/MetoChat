@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A peer UUID is routing metadata, not message content or an MLS key. Reserve it in the
 * owner-bound local database BEFORE the idempotent direct-birth RPC: if its reply disappears
 * before a Welcome/Room bootstrap ID exists, the initiating installation can retry on restart.
 * The real MLS signer, KeyPackages, Welcome and message history remain native/SQLCipher-only. */
internal interface MlsDirectBirthIntentStore {
    suspend fun reserve(ownerId: String, senderDeviceId: String, peerId: String): Boolean
    suspend fun pending(ownerId: String, senderDeviceId: String): List<String>
    /** Only after native Welcome activation and the exact bootstrap reservation have completed. */
    suspend fun complete(ownerId: String, senderDeviceId: String, peerId: String): Boolean
}

@Serializable
internal data class MlsDirectBirthIntent(
    val ownerId: String, val senderDeviceId: String, val peerId: String,
)

internal class RoomMlsDirectBirthIntentStore(
    private val metadata: MetadataDao,
    private val transactions: LocalTransactions,
    private val owner: LocalDataOwner,
) : MlsDirectBirthIntentStore {
    override suspend fun reserve(ownerId: String, senderDeviceId: String, peerId: String): Boolean {
        if (!validRequest(ownerId, senderDeviceId, peerId)) return false
        return transactions.write {
            if (!owned(ownerId)) return@write false
            // Check ALL rows before writing: malformed/other-account state must not silently
            // create another chat. The same peer may be retried even at the capacity limit.
            val saved = metadata.listByPrefix(PREFIX)
            if (saved.size > MAX_PENDING) error("Invalid MLS direct birth intent count")
            saved.forEach { decode(it, ownerId) }
            if (saved.any { it.name == PREFIX + peerId }) {
                return@write decode(saved.first { it.name == PREFIX + peerId }, ownerId)
                    .senderDeviceId == senderDeviceId && owner.userId.value == ownerId
            }
            if (saved.size == MAX_PENDING) return@write false
            metadata.put(MetadataEntity(PREFIX + peerId,
                Json.encodeToString(MlsDirectBirthIntent(ownerId, senderDeviceId, peerId))))
            owner.userId.value == ownerId
        }
    }

    override suspend fun pending(ownerId: String, senderDeviceId: String): List<String> {
        if (owner.userId.value != ownerId || !DEVICE_ID.matches(senderDeviceId)) return emptyList()
        // A missing owner marker is an interrupted wipe/corrupt local database, not an empty
        // retry list. Do not report the foreground pass healthy while reservations might remain.
        check(metadata.get(MetadataEntity.OWNER_USER_ID) == ownerId) {
            "MLS direct birth owner is unavailable"
        }
        val saved = metadata.listByPrefix(PREFIX)
        if (saved.size > MAX_PENDING) error("Invalid MLS direct birth intent count")
        val intents = saved.map { decode(it, ownerId) }
        if (owner.userId.value != ownerId) return emptyList()
        return intents.filter { it.senderDeviceId == senderDeviceId }.map { it.peerId }
    }

    override suspend fun complete(ownerId: String, senderDeviceId: String, peerId: String): Boolean {
        if (!validRequest(ownerId, senderDeviceId, peerId)) return false
        return transactions.write {
            if (!owned(ownerId)) return@write false
            val key = PREFIX + peerId
            val saved = metadata.get(key) ?: return@write true // Lost cleanup reply.
            if (decode(MetadataEntity(key, saved), ownerId).senderDeviceId != senderDeviceId) {
                return@write false
            }
            metadata.delete(key)
            owner.userId.value == ownerId
        }
    }

    private suspend fun owned(ownerId: String): Boolean =
        owner.userId.value == ownerId && metadata.get(MetadataEntity.OWNER_USER_ID) == ownerId

    private fun validRequest(ownerId: String, senderDeviceId: String, peerId: String): Boolean =
        canonical(ownerId) && canonical(peerId) && ownerId != peerId &&
            DEVICE_ID.matches(senderDeviceId) && owner.userId.value == ownerId

    private fun decode(row: MetadataEntity, ownerId: String): MlsDirectBirthIntent {
        val peerId = row.name.removePrefix(PREFIX)
        val saved = Json.decodeFromString<MlsDirectBirthIntent>(row.value)
        if (!row.name.startsWith(PREFIX) || !canonical(peerId) ||
            saved.ownerId != ownerId || saved.peerId != peerId || peerId == ownerId ||
            !DEVICE_ID.matches(saved.senderDeviceId)
        ) error("Invalid MLS direct birth intent")
        return saved
    }

    private fun canonical(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)

    private companion object {
        const val PREFIX = "mls:direct:birth:"
        const val MAX_PENDING = 100
        val DEVICE_ID = Regex("^[A-Za-z0-9_-]{8,128}$")
    }
}
