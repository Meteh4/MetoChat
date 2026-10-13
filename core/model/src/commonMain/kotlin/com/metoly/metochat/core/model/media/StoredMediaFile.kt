package com.metoly.metochat.core.model.media

/** What a downloaded file of a message is, so the storage list can name and group it. */
public enum class MediaFileKind {
    Image,
    Video,
    Audio,
    Document,
}

/**
 * A file of a message that this device downloaded and kept.
 *
 * The copy lives in the app's private media directory, which the OS does not clear, and its record
 * survives restarts: what was downloaded once plays, opens and shows again without a connection,
 * and the storage list can account for every byte the app holds.
 *
 * @property path the file's object path in the message-media bucket. Stored files never change, so
 *   the path identifies the file — and the same file of two forwarded messages is one copy.
 * @property localPath where this device's copy is.
 * @property fileName the name it was sent with, shown in the storage list and to apps that open it.
 * @property sizeBytes the copy's size on disk.
 * @property downloadedAtMicros when the download finished, in microseconds since the epoch.
 * @property savedToDevice whether it was also saved to the device gallery, so saving it again is
 *   not offered as if it were new.
 */
public data class StoredMediaFile(
    val path: String,
    val localPath: String,
    val fileName: String,
    val kind: MediaFileKind,
    val mimeType: String?,
    val sizeBytes: Long,
    val downloadedAtMicros: Long,
    val savedToDevice: Boolean,
)
