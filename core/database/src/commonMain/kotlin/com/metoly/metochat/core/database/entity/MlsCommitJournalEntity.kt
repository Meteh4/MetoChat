@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/**
 * Durable receive fence between the OpenMLS provider and the application transaction domain.
 *
 * The journal contains only encrypted MLS ciphertext/AAD, identifiers, and state digests. It never
 * stores plaintext or a serialized MLS state snapshot. A recovery worker compares the recorded
 * pre/post state digests with the provider's current state before it resumes or blocks a receive.
 */
@Entity(
    tableName = "mls_commit_journal",
    primaryKeys = ["owner_id", "local_device_id", "group_id", "canonical_id"],
    indices = [
        Index(value = ["owner_id", "phase"]),
        Index(value = ["owner_id", "local_device_id", "created_at_millis"]),
    ],
)
public data class MlsCommitJournalEntity(
    @ColumnInfo(name = "owner_id")
    val ownerId: String,
    @ColumnInfo(name = "local_device_id")
    val localDeviceId: String,
    @ColumnInfo(name = "group_id")
    val groupId: ByteArray,
    @ColumnInfo(name = "canonical_id")
    val canonicalId: String,
    @ColumnInfo(name = "conversation_id")
    val conversationId: String,
    @ColumnInfo(name = "event_kind")
    val eventKind: String,
    @ColumnInfo(name = "epoch")
    val epoch: Long,
    @ColumnInfo(name = "ciphertext")
    val ciphertext: ByteArray,
    @ColumnInfo(name = "authenticated_data")
    val authenticatedData: ByteArray,
    @ColumnInfo(name = "content_digest")
    val contentDigest: ByteArray,
    @ColumnInfo(name = "pre_state_digest")
    val preStateDigest: ByteArray,
    @ColumnInfo(name = "post_state_digest")
    val postStateDigest: ByteArray,
    @ColumnInfo(name = "phase")
    val phase: String,
    @ColumnInfo(name = "created_at_millis")
    val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at_millis")
    val updatedAtMillis: Long,
)
