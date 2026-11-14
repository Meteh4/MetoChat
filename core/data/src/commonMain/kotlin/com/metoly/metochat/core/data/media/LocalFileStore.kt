@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlinx.io.RawSink
import kotlinx.io.RawSource

/**
 * Files on this device, addressed by absolute path or platform URI (`content://` on Android).
 * An interface so the delivery pipeline can be tested without a file system.
 */
internal interface LocalFileStore {

    suspend fun readBytes(uri: String): ByteArray

    /** Opens [uri] for streaming; the caller closes the source. */
    fun open(uri: String): RawSource

    fun size(uri: String): Long

    fun exists(uri: String): Boolean

    /**
     * Files under [directory], each with the time it was last written (epoch milliseconds).
     *
     * A file whose time cannot be read is **left out** rather than reported with a guess: the caller here is a retention
     * sweep, and a sweep that deletes what it cannot date is how a cache becomes data loss. A missing directory is empty,
     * not an error — a cache may not exist yet. With [recursive], the whole tree below [directory] is read; without it,
     * one level.
     */
    suspend fun entries(directory: String, recursive: Boolean = false): List<LocalFileEntry>

    /** Path of [name] inside [directory]. */
    fun child(directory: String, name: String): String

    /** Writes [bytes] to `<directory>/<name>` (creating the directory) and returns the file's path. */
    suspend fun write(directory: String, name: String, bytes: ByteArray): String

    /** Creates [path] and its parents as directories when missing. */
    fun createDirectory(path: String)

    /** Opens a new file for writing, creating its directory. */
    fun create(path: String): RawSink

    suspend fun move(from: String, to: String)

    /** Copies [from] (a path or URI) to the path [to], creating its directory. */
    suspend fun copy(from: String, to: String)

    /** Deletes a file or a directory with its contents. Missing files are ignored. */
    suspend fun delete(path: String)

    /**
     * Work directory for the files of one outgoing message, removed once it is stored or
     * discarded. Inside [outboxRoot], which is persistent (not a cache): messages waiting for a
     * connection survive app restarts and the system clearing caches.
     */
    /**
     * `outbox/<clientId>`, the pre-P01-020 shape. Sends no longer use it: a work directory is `<outboxRoot>/<owner>/<clientId>`
     * ([ScratchFiles.directoryFor]), because a directory that names only the client id is one an owner switch can inherit.
     */
    fun outboxDirectory(clientId: String): String

    /** Parent of every [outboxDirectory]. */
    fun outboxRoot(): String

    /** Directory of downloaded documents (cache). */
    fun downloadsDirectory(): String

    /**
     * Directory of the message files this device downloaded and kept. Persistent, unlike
     * [downloadsDirectory]: what was downloaded on purpose has to survive the OS clearing caches,
     * so media keeps playing, opening and showing offline.
     */
    fun mediaDirectory(): String

    /** Directory of voice recordings that are not sent yet (cache). */
    fun recordingsDirectory(): String

    /** Persistent app-private files of the device-local sticker library. */
    fun stickerLibraryDirectory(): String

    /** Session-scoped cache directory of downloaded DSAR `.zip` data exports (ADR 0037). */
    fun exportsDirectory(): String
}

/** One file under a directory: its path, and when it was last written in epoch milliseconds (P06-017). */
internal data class LocalFileEntry(val path: String, val modifiedAtMillis: Long)
