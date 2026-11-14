@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.entity.MessageEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What sits beside a sealed message's ciphertext, sealed too (P01-018).
 *
 * A reply preview holds the **quoted message's text** and a link preview holds a URL and the title the server resolved — content, not metadata in the harmless sense.
 * Both were written locally next to the ciphertext of a sealed message, because the send RPC returns no `reply_to` and the app keeps the quote it already had.
 */
@Serializable
internal data class MessageMetadataPayload(val reply: String? = null, val linkPreview: String? = null)

/**
 * Seals and opens the columns beside a sealed row's content (P01-018).
 *
 * Scope is deliberate: only `is_encrypted = 1` rows are touched. A plaintext conversation keeps today's behaviour, which `docs/security/message-cache-policy.md`
 * states as a product choice rather than a cache decision — pretending otherwise here would be a claim the policy does not make.
 *
 * The record key is the **message id**, so the quote of one message cannot be moved onto another, and the owner comes from the account that wrote it, so a database
 * copied to another account shows no quotes at all.
 *
 * **A vault that refuses leaves the row exactly as it is.** Sealing happens on the way to storage, and a row that cannot be sealed is stored as it was rather than
 * with its quote deleted: losing a quote is a nuisance, and a database that silently loses them on a lock screen is worse than one that keeps them for a while.
 */
internal class MessageMetadataProtector(
    records: ProtectedRecordStore,
) {

    private val text = SealedRecordText(records, label = LABEL, schemaGeneration = SCHEMA_GENERATION)

    /** The row to store: unchanged when nothing needs sealing, sealed beside its ciphertext otherwise. */
    suspend fun sealEntity(ownerId: String, entity: MessageEntity): MessageEntity {
        if (!entity.isEncrypted) return entity
        if (entity.replyJson == null && entity.linkPreviewJson == null) return entity
        if (isSealed(entity.replyJson)) return entity
        val payload = MessageMetadataPayload(reply = entity.replyJson, linkPreview = entity.linkPreviewJson)
        val sealed = text.seal(ownerId, entity.id, Json.encodeToString(MessageMetadataPayload.serializer(), payload))
            ?: return entity
        return entity.copy(replyJson = sealed, linkPreviewJson = null)
    }

    /** The row as the rest of the app reads it: the two columns plaintext again, or left out when the vault refuses. */
    suspend fun openEntity(ownerId: String, entity: MessageEntity): MessageEntity {
        val sealed = entity.replyJson ?: return entity
        if (!isSealed(sealed)) return entity
        val payload = when (val opened = text.open(ownerId, entity.id, sealed)) {
            is SealedTextOpen.Opened -> runCatching {
                Json.decodeFromString(MessageMetadataPayload.serializer(), opened.plaintext)
            }.getOrNull()
            is SealedTextOpen.Refused, is SealedTextOpen.Legacy -> null
        } ?: return entity.copy(replyJson = null, linkPreviewJson = null)
        return entity.copy(replyJson = payload.reply, linkPreviewJson = payload.linkPreview)
    }

    /** Whether [stored] is a sealed payload rather than the JSON this column held before P01-018. */
    fun isSealed(stored: String?): Boolean = stored != null && text.isSealed(stored)

    private companion object {
        const val LABEL = "message-metadata"
        const val SCHEMA_GENERATION = 1
    }
}
