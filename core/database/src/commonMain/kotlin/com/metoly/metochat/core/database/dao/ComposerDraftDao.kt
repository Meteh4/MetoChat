@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.ComposerDraftEntity

/**
 * The unsent text of each conversation (ADR 0034). One row per conversation: the composer holds
 * one message, so a newer draft replaces the stored one.
 */
@Dao
public interface ComposerDraftDao {

    /** The stored draft of [conversationId], `null` when its composer is empty. */
    @Query("SELECT * FROM composer_drafts WHERE conversation_id = :conversationId")
    public suspend fun get(conversationId: String): ComposerDraftEntity?

    @Upsert
    public suspend fun upsert(draft: ComposerDraftEntity)

    /** Forgets the draft once it was sent, discarded, or its chat was deleted. */
    @Query("DELETE FROM composer_drafts WHERE conversation_id = :conversationId")
    public suspend fun delete(conversationId: String)
}
