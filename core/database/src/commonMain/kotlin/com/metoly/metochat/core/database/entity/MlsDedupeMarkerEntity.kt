@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/**
 * Durable identity marker for one accepted incoming MLS event.
 *
 * The digest binds the marker to the exact canonical ciphertext identity supplied by the caller;
 * the owner and binary group ID keep replay state inside the authenticated local namespace.
 */
@Entity(
    tableName = "mls_dedupe_markers",
    primaryKeys = ["owner_id", "group_id", "canonical_id"],
    indices = [Index(value = ["owner_id", "canonical_id"])],
)
public data class MlsDedupeMarkerEntity(
    @ColumnInfo(name = "owner_id")
    val ownerId: String,
    @ColumnInfo(name = "group_id")
    val groupId: ByteArray,
    @ColumnInfo(name = "canonical_id")
    val canonicalId: String,
    @ColumnInfo(name = "content_digest")
    val contentDigest: ByteArray,
)
