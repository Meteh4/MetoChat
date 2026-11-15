@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/**
 * One authenticated incoming MLS event after the group operation has accepted it.
 *
 * The row contains ciphertext and authenticated-data bytes only. Plaintext is deliberately absent;
 * the event is released to application code only after the group-state, event, and dedupe writes
 * have committed together. `groupId` remains a SQLite BLOB so binary GroupIds cannot collide after
 * text conversion.
 */
@Entity(
    tableName = "mls_incoming_events",
    primaryKeys = ["owner_id", "group_id", "canonical_id"],
    indices = [
        Index(value = ["owner_id", "conversation_id"]),
        Index(value = ["owner_id", "canonical_id"]),
    ],
)
public data class MlsIncomingEventEntity(
    @ColumnInfo(name = "owner_id")
    val ownerId: String,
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
)
