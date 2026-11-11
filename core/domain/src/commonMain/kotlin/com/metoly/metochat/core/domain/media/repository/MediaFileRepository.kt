@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.StoredMediaFile
import kotlinx.coroutines.flow.Flow

/**
 * The message files this device downloaded and kept, so media works offline (PROJECT_RULES §8).
 *
 * A copy is written to the app's private media directory — persistent, unlike a cache the OS may
 * clear — and recorded so the app knows what it holds. A bubble can show a download control
 * instead of a play control, playback can be promised only for a file that is really there, and a
 * storage list can account for every byte.
 */
public interface MediaFileRepository {

    /**
     * This device's copy of the file at [path], or `null` when it does not have one. A record whose
     * file is gone (deleted outside the app) is forgotten on the way, so the answer is always the
     * truth on disk rather than what a table once claimed.
     */
    public suspend fun localFileFor(path: String): String?

    /** Every file this device holds, newest first. Records of missing files are left out. */
    public fun storedFiles(): Flow<List<StoredMediaFile>>

    /**
     * This device's copy of the file at [path], downloading it first when needed. One download runs
     * per file: a second caller waits and then receives the same copy, and a download that is
     * canceled leaves nothing behind.
     *
     * @param fileName the name the copy keeps, so the storage list and any app that opens the file
     *   show what it is.
     * @param sizeBytes the **plain file's** size, as the message declares it — the size of what ends
     *   up on the device, not of the object in Storage (a sealed object is larger by one tag per
     *   chunk). Without it progress cannot be a fraction and [onProgress] reports `null`; for a
     *   sealed file it is also what proves the whole object arrived, since a stream truncated on a
     *   chunk boundary opens cleanly but short.
     * @param key the key of a sealed object (ADR 0048 §2.6): the download is ciphertext and is
     *   opened into the copy, so what ends up on the device is the plain file and what Storage
     *   holds never is.
     * @param manifest the sealed object's manifest (P06-012), or `null` for a message that predates it. When present it is
     *   verified **before** the first byte is fetched: a manifest claiming an absurd chunk count, naming another object, or
     *   forged under a different key is refused with no network request at all (P06-021).
     * @param onProgress the fraction downloaded, 0..1, or `null` while the size is unknown. Called
     *   on the download's dispatcher, so it must not block.
     */
    public suspend fun ensureDownloaded(
        path: String,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String? = null,
        sizeBytes: Long? = null,
        key: FileKey? = null,
        manifest: AttachmentManifest? = null,
        onProgress: (Float?) -> Unit = {},
    ): AppResult<String, MediaError>

    /** Deletes the copy of the file at [path] and forgets it. A file that is not there is ignored. */
    public suspend fun delete(path: String)

    /**
     * Deletes every copy and forgets them all: the storage list's "free the space".
     *
     * Includes the cache of decrypted copies this device rendered — the plaintext of protected photos and poster frames that
     * an image loader needed and kept (P06-017). They are not copies the app promises to keep, so nothing is lost but a
     * re-fetch, and leaving them would mean "free the space" freed everything except what was protected.
     */
    public suspend fun deleteAll()

    /** Records that the file at [path] was saved to the device gallery, so it is not offered again. */
    public suspend fun markSavedToDevice(path: String)
}
