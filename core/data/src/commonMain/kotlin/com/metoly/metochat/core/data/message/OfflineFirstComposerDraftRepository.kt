@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.e2ee.MlsNativeDraftStore
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.MlsRoutingMode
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
 * send draft content over the network. A routing check may use the participant-scoped server
 * requirement; if it is unavailable, saving is withheld instead of persisting an MLS draft in
 * plaintext Room. MLS drafts live only in the owner-bound encrypted native session store, never
 * the legacy composer table. A failed draft write is logged and left out, not retried in Room.
 */
internal class OfflineFirstComposerDraftRepository(
    private val drafts: ComposerDraftDao,
    private val owner: LocalDataOwner,
    private val clock: Clock,
    private val mlsRouting: MlsRoutingGate,
    private val native: MlsNativeDraftStore?,
) : ComposerDraftRepository {

    private val log = Logger.withTag("ComposerDraftRepository")

    override suspend fun readDraft(conversationId: ConversationId): ComposerDraft? {
        val userId = owner.userId.value ?: return null
        return when (mlsRouting.mode(conversationId.value)) {
            MlsRoutingMode.MlsOnly -> {
                // A previous client may have cached a stale plaintext draft. Never display it
                // as an MLS draft, and erase it without transferring its bytes to the native DB.
                eraseLegacyDraft(conversationId)
                suspendRunCatching { native?.readDraft(userId, conversationId.value) }
                    .onFailure { error -> log.w(error) { "Reading the protected draft failed" } }
                    .getOrNull()?.takeIf { owner.userId.value == userId }
            }
            MlsRoutingMode.Legacy -> suspendRunCatching { drafts.get(conversationId.value) }
                .onFailure { error -> log.w(error) { "Reading the composer draft failed" } }
                .getOrNull()?.toDomain()?.takeIf { owner.userId.value == userId }
            MlsRoutingMode.Unavailable -> null
        }
    }

    override suspend fun saveDraft(conversationId: ConversationId, draft: ComposerDraft) {
        val userId = owner.userId.value ?: return
        if (draft.isEmpty) {
            clearDraft(conversationId)
            return
        }
        when (mlsRouting.mode(conversationId.value)) {
            MlsRoutingMode.MlsOnly -> {
                eraseLegacyDraft(conversationId)
                suspendRunCatching {
                    if (owner.userId.value == userId) native?.saveDraft(userId, conversationId.value, draft)
                }.onFailure { error -> log.w(error) { "Saving the protected draft failed" } }
            }
            MlsRoutingMode.Legacy -> suspendRunCatching {
                if (owner.userId.value == userId) drafts.upsert(
                    ComposerDraftEntity(
                        conversationId = conversationId.value,
                        text = draft.text,
                        replyJson = draft.replyTo?.let { reply -> LocalJson.encodeToString(serializer<ReplyPreview>(), reply) },
                        updatedAtMicros = clock.now().toEpochMicros(),
                    ),
                )
            }.onFailure { error -> log.w(error) { "Saving the composer draft failed" } }
            MlsRoutingMode.Unavailable -> Unit // Never assume an offline ID is legacy.
        }
    }

    override suspend fun clearDraft(conversationId: ConversationId) {
        val userId = owner.userId.value ?: return
        // Deletion has no plaintext side effects and is safe even if routing is unavailable.
        eraseLegacyDraft(conversationId)
        suspendRunCatching { native?.clearDraft(userId, conversationId.value) }
            .onFailure { error -> log.w(error) { "Clearing the protected draft failed" } }
    }

    private suspend fun eraseLegacyDraft(conversationId: ConversationId) {
        suspendRunCatching { drafts.delete(conversationId.value) }
            .onFailure { error -> log.w(error) { "Clearing the legacy composer draft failed" } }
    }
}

/** A stored row as the chat screen reads it; a reply this version cannot decode is left out. */
private fun ComposerDraftEntity.toDomain(): ComposerDraft = ComposerDraft(
    text = text,
    replyTo = replyJson?.let { json ->
        runCatching { LocalJson.decodeFromString(serializer<ReplyPreview>(), json) }.getOrNull()
    },
)
