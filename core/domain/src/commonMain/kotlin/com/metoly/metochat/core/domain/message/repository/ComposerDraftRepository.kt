@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ComposerDraft

/**
 * The unsent text of each conversation, kept on this device (ADR 0034).
 *
 * It is written after the user stops typing and read when the chat opens, so switching chats —
 * or closing the app — never loses what was written. Nothing here reaches the server: a draft is
 * private to this device and is erased with the rest of the account's data on sign-out.
 *
 * Every call is best effort: a draft that cannot be stored is only worth a log line, never an
 * error on the screen.
 */
public interface ComposerDraftRepository {

    /** The stored draft of [conversationId]; `null` when its composer is empty or unreadable. */
    public suspend fun readDraft(conversationId: ConversationId): ComposerDraft?

    /** Replaces the stored draft of [conversationId] with [draft]. */
    public suspend fun saveDraft(conversationId: ConversationId, draft: ComposerDraft)

    /** Forgets the draft of [conversationId] (it was sent, discarded, or its chat was deleted). */
    public suspend fun clearDraft(conversationId: ConversationId)
}
