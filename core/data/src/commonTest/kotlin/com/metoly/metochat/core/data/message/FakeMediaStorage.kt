@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.LocalFileEntry
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.VideoDetails
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.model.media.VideoEdits
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import com.metoly.metochat.core.network.media.StorageRejectedException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.readByteArray

/** Files on the "device", by path. Directories are path prefixes. */
internal class FakeLocalFileStore : LocalFileStore {

    val files = mutableMapOf<String, ByteArray>()

    override suspend fun readBytes(uri: String): ByteArray = files[uri] ?: throw NoSuchElementException(uri)

    override fun open(uri: String): RawSource = Buffer().apply { write(files[uri] ?: throw NoSuchElementException(uri)) }

    override fun size(uri: String): Long = files[uri]?.size?.toLong() ?: throw NoSuchElementException(uri)

    override fun exists(uri: String): Boolean = uri in files

    override fun child(directory: String, name: String): String = "$directory/$name"

    override suspend fun write(directory: String, name: String, bytes: ByteArray): String =
        child(directory, name).also { files[it] = bytes }

    override fun createDirectory(path: String) = Unit

    override fun create(path: String): RawSink = object : RawSink {
        private val buffer = Buffer()
        override fun write(source: Buffer, byteCount: Long) = buffer.write(source, byteCount)
        override fun flush() = Unit
        override fun close() {
            files[path] = buffer.readByteArray()
        }
    }

    override suspend fun move(from: String, to: String) {
        files[to] = files.remove(from) ?: throw NoSuchElementException(from)
    }

    override suspend fun copy(from: String, to: String) {
        files[to] = files[from]?.copyOf() ?: throw NoSuchElementException(from)
    }

    override suspend fun delete(path: String) {
        files.keys.removeAll { it == path || it.startsWith("$path/") }
    }

    /** When each file was last written (epoch milliseconds). A file with no entry here cannot be dated and is not listed. */
    val modifiedAtMillis = mutableMapOf<String, Long>()

    override suspend fun entries(directory: String, recursive: Boolean): List<LocalFileEntry> {
        val prefix = "$directory/"
        return files.keys
            .filter { it.startsWith(prefix) }
            .filter { recursive || !it.removePrefix(prefix).contains('/') }
            .mapNotNull { path -> modifiedAtMillis[path]?.let { LocalFileEntry(path, it) } }
    }

    override fun outboxDirectory(clientId: String): String = "${outboxRoot()}/$clientId"

    override fun outboxRoot(): String = "files/outbox"

    override fun downloadsDirectory(): String = "cache/downloads"

    override fun mediaDirectory(): String = "files/media"

    override fun recordingsDirectory(): String = "cache/recordings"

    override fun stickerLibraryDirectory(): String = "files/sticker_library"

    override fun exportsDirectory(): String = "cache/exports"
}

/** The `chat-media` bucket in memory. */
internal class FakeMediaRemoteDataSource : MediaRemoteDataSource {

    val objects = mutableMapOf<String, ByteArray>()
    val uploadedPaths = mutableListOf<String>()
    val uploadedTypes = mutableListOf<String>()
    val deletedPaths = mutableListOf<String>()
    var uploadError: Throwable? = null

    /** When set, uploads report half of their bytes and then wait for it. */
    var uploadGate: CompletableDeferred<Unit>? = null

    /** Writes downloads in pieces of this many bytes, so progress can be watched moving. */
    var downloadChunkSize: Int = 0

    /** How many downloads were actually started: a manifest refused before the fetch must leave this at zero. */
    var downloadAttempts: Int = 0

    override fun authenticatedUrl(path: String): String = "https://storage.test/$path"

    override fun authorizationHeaders(): Map<String, String> = mapOf("Authorization" to "Bearer test")

    override suspend fun upload(path: String, content: Source, size: Long, contentType: String, onProgress: (sentBytes: Long) -> Unit) {
        uploadError?.let { throw it }
        uploadGate?.let { gate ->
            onProgress(size / 2)
            gate.await()
        }
        objects[path] = content.readByteArray()
        uploadedPaths += path
        uploadedTypes += contentType
        onProgress(size)
    }

    override suspend fun signedUrl(path: String, expiresIn: Duration): String =
        "https://storage.test/signed/$path?expiresIn=${expiresIn.inWholeSeconds}"

    override suspend fun download(path: String, destination: RawSink) {
        downloadAttempts++
        val bytes = objects[path] ?: throw StorageRejectedException(StorageRejectedException.Reason.NotFound, path)
        destination.use { sink ->
            if (downloadChunkSize <= 0) {
                sink.write(Buffer().apply { write(bytes) }, bytes.size.toLong())
                return@use
            }
            bytes.toList().chunked(downloadChunkSize).forEach { piece ->
                sink.write(Buffer().apply { write(piece.toByteArray()) }, piece.size.toLong())
            }
        }
    }

    override suspend fun delete(paths: List<String>) {
        deletedPaths += paths
        paths.forEach { objects.remove(it) }
    }
}

/** "Compresses" by returning the photo as it is. */
internal val PassThroughImageCompressor = ImageCompressor { bytes, _, _, _ -> bytes }

internal class FakeVideoInspector(private val details: VideoDetails = VideoDetails()) : VideoInspector {
    override suspend fun inspect(uri: String): VideoDetails = if (uri.isEmpty()) VideoDetails() else details
}

/**
 * "Transcodes" by writing [outputBytes] bytes to the output path, remembering what it was asked,
 * and reporting half-way progress first.
 */
internal class FakeVideoTranscoder(private val files: FakeLocalFileStore, private val outputBytes: Int = 500) : VideoTranscoder {
    val calls = mutableListOf<Triple<String, VideoEdits, Boolean>>()

    override val isSupported: Boolean = true

    override suspend fun transcode(
        uri: String,
        edits: VideoEdits,
        reencode: Boolean,
        outputPath: String,
        onProgress: (Float) -> Unit,
    ) {
        calls += Triple(uri, edits, reencode)
        onProgress(0.5f)
        files.files[outputPath] = ByteArray(outputBytes) { 7 }
    }
}
