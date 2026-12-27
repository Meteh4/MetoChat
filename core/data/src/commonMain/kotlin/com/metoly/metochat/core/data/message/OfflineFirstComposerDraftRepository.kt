@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.database.dao.ComposerDraftDao
import com.metoly.metochat.core.database.entity.ComposerDraftEntity
import com.metoly.metochat.core.domain.message.repository.ComposerDraftRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.model.message.ReplyPreview
import kotlin.time.Clock
import kotlinx.serialization.serializer

/**
 * Composer drafts on the device (ADR 0034).
 *
 * They are written and read only for the account the database belongs to (R-OFF-6) and never
 * touch the network: a draft is this device's own copy of what was typed, so it is also there
 * with no connection. A draft that cannot be read or written is logged and left out rather than
 * shown as an error — losing one is a nuisance, an error dialog on every keystroke is not.
 *
 * Drafts written by the legacy pre-plaintext (removed-E2EE) format (`sealed1:` payloads) cannot be read by this
 * version and are left out.
 */
internal class OfflineFirstComposerDraftRepository(
    private val drafts: ComposerDraftDao,
    private val owner: LocalDataOwner,
    private val clock: Clock,
) : ComposerDraftRepository {

    private val log = Logger.withTag("ComposerDraftRepository")

    override suspend fun readDraft(conversationId: ConversationId): ComposerDraft? {
        if (owner.userId.value == null) return null
        val row = suspendRunCatching { drafts.get(conversationId.value) }
            .onFailure { error -> log.w(error) { "Reading the composer draft failed" } }
            .getOrNull() ?: return null
        if (row.text.startsWith(LEGACY_SEALED_PREFIX)) {
            log.w { "A composer draft in the legacy sealed format was left out: ${conversationId.value}" }
            return null
        }
        return row.toDomain()
    }

    override suspend fun saveDraft(conversationId: ConversationId, draft: ComposerDraft) {
        if (owner.userId.value == null) return
        if (draft.isEmpty) {
            clearDraft(conversationId)
            return
        }
        suspendRunCatching {
            val replyJson = draft.replyTo?.let { reply -> LocalJson.encodeToString(serializer<ReplyPreview>(), reply) }
            drafts.upsert(
                ComposerDraftEntity(
                    conversationId = conversationId.value,
                    text = draft.text,
                    replyJson = replyJson,
                    updatedAtMicros = clock.now().toEpochMicros(),
                ),
            )
        }.onFailure { error -> log.w(error) { "Saving the composer draft failed" } }
    }

    override suspend fun clearDraft(conversationId: ConversationId) {
        if (owner.userId.value == null) return
        suspendRunCatching { drafts.delete(conversationId.value) }
            .onFailure { error -> log.w(error) { "Clearing the composer draft failed" } }
    }

    private companion object {
        const val LEGACY_SEALED_PREFIX: String = "sealed1:"
    }
}

/** A stored row as the chat screen reads it; a reply this version cannot decode is left out. */
private fun ComposerDraftEntity.toDomain(): ComposerDraft = ComposerDraft(
    text = text,
    replyTo = replyJson?.let { json ->
        runCatching { LocalJson.decodeFromString(serializer<ReplyPreview>(), json) }.getOrNull()
    },
)
