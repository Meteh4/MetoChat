@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.e2ee.ComposerDraftProtector
import com.metoly.metochat.core.data.e2ee.DraftOpen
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
 */
internal class OfflineFirstComposerDraftRepository(
    private val drafts: ComposerDraftDao,
    private val owner: LocalDataOwner,
    private val clock: Clock,
    private val protector: ComposerDraftProtector,
) : ComposerDraftRepository {

    private val log = Logger.withTag("ComposerDraftRepository")

    override suspend fun readDraft(conversationId: ConversationId): ComposerDraft? {
        val ownerId = owner.userId.value ?: return null
        val row = suspendRunCatching { drafts.get(conversationId.value) }
            .onFailure { error -> log.w(error) { "Reading the composer draft failed" } }
            .getOrNull() ?: return null
        // A sealed draft is opened under the account and the conversation it was written for (P01-015): another account's row, or one moved to another chat, does
        // not open, and the screen shows no draft rather than a sentence belonging to someone else.
        return when (val opened = protector.open(ownerId, conversationId.value, row.text)) {
            is DraftOpen.Sealed -> ComposerDraft(text = opened.text, replyTo = opened.replyJson.toReplyPreview())
            is DraftOpen.Legacy -> row.toDomain()
            is DraftOpen.Refused -> {
                log.w { "A composer draft could not be opened (${opened.state}): ${conversationId.value}" }
                null
            }
        }
    }

    override suspend fun saveDraft(conversationId: ConversationId, draft: ComposerDraft) {
        if (owner.userId.value == null) return
        if (draft.isEmpty) {
            clearDraft(conversationId)
            return
        }
        suspendRunCatching {
            val ownerId = owner.userId.value ?: return@suspendRunCatching
            val replyJson = draft.replyTo?.let { reply -> LocalJson.encodeToString(serializer<ReplyPreview>(), reply) }
            // Sealed before it is durable, and written **nowhere** if it cannot be sealed: a draft in the clear is the thing this box exists to stop.
            val sealed = protector.seal(ownerId, conversationId.value, draft.text, replyJson)
            if (sealed == null) {
                log.w { "A composer draft was not saved: the vault refused (${protector.lastState})" }
                return@suspendRunCatching
            }
            drafts.upsert(
                ComposerDraftEntity(
                    conversationId = conversationId.value,
                    text = sealed,
                    replyJson = null,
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
}

/**
 * A quote this version cannot decode is left out of a **legacy** row, as before.
 *
 * A sealed draft is different: the quote is authenticated together with the text, so a payload that does not decode is a payload that did not open, and it never
 * reaches here (P01-015).
 */
private fun String?.toReplyPreview(): ReplyPreview? = this?.let { json ->
    runCatching { LocalJson.decodeFromString(serializer<ReplyPreview>(), json) }.getOrNull()
}

/** A stored row as the chat screen reads it; a reply this version cannot decode is left out. */
private fun ComposerDraftEntity.toDomain(): ComposerDraft = ComposerDraft(
    text = text,
    replyTo = replyJson?.let { json ->
        runCatching { LocalJson.decodeFromString(serializer<ReplyPreview>(), json) }.getOrNull()
    },
)
