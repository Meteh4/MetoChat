@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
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
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.serializer

/**
 * Composer drafts on the device (ADR 0034).
 *
 * They are written and read only for the account the database belongs to (R-OFF-6) and never
 * send draft content over the network. A routing check may use the participant-scoped server
 * requirement; if it is unavailable, saving is withheld instead of persisting an MLS draft in
 * plaintext Room. MLS drafts live only in the owner-bound encrypted native session store, never
 * the legacy composer table. A first-release client also refuses new Room drafts in historical
 * legacy chats. A failed protected write is logged and left out, not retried in Room.
 */
internal class OfflineFirstComposerDraftRepository(
    private val drafts: ComposerDraftDao,
    private val owner: LocalDataOwner,
    private val clock: Clock,
    private val mlsRouting: MlsRoutingGate,
    private val native: MlsNativeDraftStore?,
    private val nativeGroups: MlsNativeApplicationStore? = native as? MlsNativeApplicationStore,
    /** Only historical fake-remote unit fixtures may continue using the pre-cutover Room path. */
    private val legacyWriteFixturesEnabled: Boolean = false,
) : ComposerDraftRepository {

    private val log = Logger.withTag("ComposerDraftRepository")

    override suspend fun readDraft(conversationId: ConversationId): ComposerDraft? {
        val userId = owner.userId.value ?: return null
        return when (draftMode(userId, conversationId)) {
            MlsRoutingMode.MlsOnly -> {
                // A previous client may have cached a stale plaintext draft. Never display it
                // as an MLS draft, and erase it without transferring its bytes to the native DB.
                eraseLegacyDraft(conversationId)
                suspendRunCatching { native?.readDraft(userId, conversationId.value) }
                    .onFailure { error -> log.w(error) { "Reading the protected draft failed" } }
                    .getOrNull()?.takeIf { owner.userId.value == userId }
            }
            MlsRoutingMode.Legacy -> {
                if (!legacyWriteFixturesEnabled) null else suspendRunCatching { drafts.get(conversationId.value) }
                    .onFailure { error -> log.w(error) { "Reading the composer draft failed" } }
                    .getOrNull()?.toDomain()?.takeIf { owner.userId.value == userId }
            }
            MlsRoutingMode.Unavailable -> null
        }
    }

    override suspend fun saveDraft(conversationId: ConversationId, draft: ComposerDraft) {
        val userId = owner.userId.value ?: return
        if (draft.isEmpty) {
            clearDraft(conversationId)
            return
        }
        when (draftMode(userId, conversationId)) {
            MlsRoutingMode.MlsOnly -> {
                eraseLegacyDraft(conversationId)
                suspendRunCatching {
                    if (owner.userId.value == userId) native?.saveDraft(userId, conversationId.value, draft)
                }.onFailure { error -> log.w(error) { "Saving the protected draft failed" } }
            }
            MlsRoutingMode.Legacy -> {
                // A first-release chat cannot publish through the old transport, so it cannot
                // create a new unencrypted Room draft either. Retain historical rows until the
                // owner explicitly clears them; do not silently reclassify them as MLS data.
                if (legacyWriteFixturesEnabled) suspendRunCatching {
                    if (owner.userId.value == userId) drafts.upsert(
                        ComposerDraftEntity(
                            conversationId = conversationId.value,
                            text = draft.text,
                            replyJson = draft.replyTo?.let { reply -> LocalJson.encodeToString(serializer<ReplyPreview>(), reply) },
                            updatedAtMicros = clock.now().toEpochMicros(),
                        ),
                    )
                }.onFailure { error -> log.w(error) { "Saving the composer draft failed" } }
            }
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

    /** A locally enrolled MLS group vetoes a stale or compromised legacy routing answer.
     * If the protected store cannot answer, do not write the draft into unencrypted Room. */
    private suspend fun draftMode(userId: String, conversationId: ConversationId): MlsRoutingMode {
        val remoteMode = mlsRouting.mode(conversationId.value)
        if (remoteMode == MlsRoutingMode.MlsOnly) return remoteMode
        val groups = nativeGroups ?: return remoteMode
        return try {
            val local = groups.hasLocalGroup(userId, conversationId.value)
            when {
                owner.userId.value != userId -> MlsRoutingMode.Unavailable
                local -> MlsRoutingMode.MlsOnly
                else -> remoteMode
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsRoutingMode.Unavailable
        }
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
