@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.message.ComposerDraft

/**
 * Owner-bound encrypted storage for local MLS drafts. A draft is NOT a wire message, but its
 * plaintext still must not be written to the legacy unencrypted Room composer table. This is
 * backed by the same locked native database as MLS ratchets, not the network or a fake store.
 */
internal interface MlsNativeDraftStore {
    suspend fun readDraft(ownerId: String, conversationId: String): ComposerDraft?
    suspend fun saveDraft(ownerId: String, conversationId: String, draft: ComposerDraft)
    suspend fun clearDraft(ownerId: String, conversationId: String)
}
