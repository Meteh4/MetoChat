@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * A message file this device downloaded and kept, so media plays offline and the storage list can
 * account for what the app holds. One row per Storage path: stored files never change, so a path
 * identifies its copy — and the same file forwarded into two chats is one copy on disk.
 *
 * @property path the file's object path in the message-media bucket.
 * @property kind a [com.metoly.metochat.core.model.media.MediaFileKind] name.
 * @property savedToDevice whether it was also saved to the device gallery.
 */
@Serializable
@Entity(tableName = "media_files")
public data class MediaFileEntity(
    @PrimaryKey
    @ColumnInfo(name = "path")
    val path: String,
    @ColumnInfo(name = "local_path")
    val localPath: String,
    @ColumnInfo(name = "file_name")
    val fileName: String,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "mime_type")
    val mimeType: String?,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long,
    @ColumnInfo(name = "downloaded_at_micros")
    val downloadedAtMicros: Long,
    @ColumnInfo(name = "saved_to_device")
    val savedToDevice: Boolean,
)
