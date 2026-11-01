@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.core.model.media.StoredMediaFile
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.Serializable

/**
 * Where the file of a message is for this device, as a bubble shows it. A file that is not here is
 * offered as a download, a file that is arriving shows how far it is, and a file that is here
 * plays, opens and shows without a connection.
 */
@Immutable
@Serializable
internal sealed interface MediaDownloadUi {

    /** Not on this device. The bubble offers a download instead of playing or showing the file. */
    @Serializable
    data object NotDownloaded : MediaDownloadUi

    /**
     * Arriving.
     *
     * @property progress the fraction received, 0..1, or `null` while the size is unknown — then
     *   the ring turns without claiming a percentage nobody knows.
     */
    @Serializable
    data class Downloading(val progress: Float?) : MediaDownloadUi

    /** On this device at [localPath]: playback, opening and showing all work offline. */
    @Serializable
    data class Downloaded(val localPath: String) : MediaDownloadUi

    /** A download was refused (no connection, the file is gone). The bubble offers it again. */
    @Serializable
    data object Failed : MediaDownloadUi
}

/** A media-viewer/gallery identity; unlike an MLS cache lookup this is only a Storage path. */
internal val MediaSource.fileKey: String
    get() = when (this) {
        is MediaSource.Remote -> path
        is MediaSource.Local -> uri
    }

/** Never use just a path as an MLS bubble identity: two authenticated refs can disagree on key. */
@Serializable
private sealed interface DownloadKey {
    @Immutable
    @Serializable
    data class Legacy(val path: String) : DownloadKey

    @Immutable
    @Serializable
    data class Mls(val source: MediaSource.Remote) : DownloadKey
}

private val MediaSource.Remote.downloadKey: DownloadKey
    get() = if (path.startsWith(MlsMediaPath.PREFIX)) DownloadKey.Mls(this) else DownloadKey.Legacy(path)

/** Captured when starting a download; a late completion from an older login is discarded. */
@Immutable
@Serializable
internal data class MediaDownloadTicket(val ownerId: String, val generation: Long, val attempt: Long)

/**
 * Session-only bubble state. Legacy entries mirror Room's downloaded-file list; MLS entries are
 * keyed by the entire native-authenticated reference and restored from the actual cache file on
 * opening a chat. No MLS key, filename, MIME type or download index is written to Room. The
 * session callback clears in-memory references on sign-out/account switch, including when no
 * chat screen is open. A missing/evicted MLS copy is checked again on the next opened timeline.
 */
@Stable
internal class MediaDownloads(
    private val currentUserId: () -> String? = { "preview" },
) {
    private val states = mutableStateMapOf<DownloadKey, MediaDownloadUi>()
    // Progress arrives from the file I/O dispatcher; never read a concurrently mutated HashMap.
    private val attempts = MutableStateFlow<Map<DownloadKey, Long>>(emptyMap())
    private val nextAttempt = MutableStateFlow(0L)
    @Volatile private var ownerId: String? = currentUserId()
    @Volatile private var generation: Long = 0

    /** Called by the session observer even when no bubble is mounted. */
    fun refreshOwner() { ensureOwner() }

    private fun ensureOwner(): Boolean {
        val current = currentUserId()
        if (current != ownerId) {
            states.clear()
            attempts.value = emptyMap()
            ownerId = current
            generation++
        }
        return current != null
    }

    /** A picked local file needs no fetch; a remote file needs a matching owner and reference. */
    fun stateOf(source: MediaSource): MediaDownloadUi {
        if (!ensureOwner()) return MediaDownloadUi.NotDownloaded
        return when (source) {
            is MediaSource.Local -> MediaDownloadUi.Downloaded(source.uri)
            is MediaSource.Remote -> states[source.downloadKey] ?: MediaDownloadUi.NotDownloaded
        }
    }

    /** A download starts; its owner-bound ticket must accompany all later progress and results. */
    fun begin(source: MediaSource.Remote): MediaDownloadTicket? {
        if (!ensureOwner()) return null
        val key = source.downloadKey
        states[key] = MediaDownloadUi.Downloading(null)
        val attempt = nextAttempt.updateAndGet { it + 1 }
        attempts.update { it + (key to attempt) }
        return MediaDownloadTicket(checkNotNull(ownerId), generation, attempt)
    }

    private fun accepts(source: MediaSource.Remote, ticket: MediaDownloadTicket): Boolean =
        currentUserId() == ticket.ownerId && ensureOwner() && ownerId == ticket.ownerId &&
            generation == ticket.generation && attempts.value[source.downloadKey] == ticket.attempt

    /** A small tick does not redraw a list of media. A late tick cannot undo a finished file. */
    fun progress(source: MediaSource.Remote, fraction: Float?, ticket: MediaDownloadTicket) {
        if (!accepts(source, ticket)) return
        val key = source.downloadKey
        val current = states[key] as? MediaDownloadUi.Downloading ?: return
        val previous = current.progress
        val movesTheRing = previous == null || fraction == null || fraction >= 1f || fraction - previous >= PROGRESS_STEP
        if (movesTheRing) states[key] = MediaDownloadUi.Downloading(fraction)
    }

    fun complete(source: MediaSource.Remote, localPath: String, ticket: MediaDownloadTicket) {
        if (!accepts(source, ticket)) return
        val key = source.downloadKey
        if (states[key] is MediaDownloadUi.Downloading) {
            states[key] = MediaDownloadUi.Downloaded(localPath)
            attempts.update { it - key }
            trimMlsStates()
        }
    }

    fun fail(source: MediaSource.Remote, ticket: MediaDownloadTicket) {
        if (!accepts(source, ticket)) return
        val key = source.downloadKey
        if (states[key] is MediaDownloadUi.Downloading) {
            states[key] = MediaDownloadUi.Failed
            attempts.update { it - key }
            trimMlsStates()
        }
    }

    fun isBusy(source: MediaSource.Remote): Boolean =
        ensureOwner() && states[source.downloadKey] is MediaDownloadUi.Downloading

    /**
     * Read-only rehydration from a native-history reference: the repository checked the exact
     * key/nonce, length, extension and disk copy. Do not override an in-flight download; if a
     * cached file was evicted, stop claiming it is playable offline.
     */
    fun refreshCachedMls(source: MediaSource.Remote, localPath: String?, viewerId: String) {
        if (!ensureOwner() || ownerId != viewerId || !source.path.startsWith(MlsMediaPath.PREFIX)) return
        val key = source.downloadKey
        if (states[key] is MediaDownloadUi.Downloading) return
        if (localPath != null) {
            states[key] = MediaDownloadUi.Downloaded(localPath)
            trimMlsStates()
        } else if (states[key] is MediaDownloadUi.Downloaded) states.remove(key)
    }

    /** Bound in-memory MLS references; Room is not an acceptable overflow index. */
    private fun trimMlsStates() {
        val keys = states.keys.toList().filterIsInstance<DownloadKey.Mls>()
        keys.filter { states[it] !is MediaDownloadUi.Downloading }
            .take((keys.size - MAX_MLS_STATES).coerceAtLeast(0))
            .forEach { states.remove(it) }
    }

    /** Room is an index of LEGACY files only. Never adopt an MLS row with no authenticated key. */
    fun publish(stored: List<StoredMediaFile>) {
        if (!ensureOwner()) return
        val ready = stored.filterNot { it.path.startsWith(MlsMediaPath.PREFIX) }
            .associate { it.path to it.localPath }
        ready.forEach { (path, localPath) ->
            val key = DownloadKey.Legacy(path)
            if (states[key] !is MediaDownloadUi.Downloading) states[key] = MediaDownloadUi.Downloaded(localPath)
        }
        states.keys.toList().filterIsInstance<DownloadKey.Legacy>()
            .filter { states[it] is MediaDownloadUi.Downloaded && it.path !in ready }
            .forEach { states.remove(it) }
    }
}

/** How far a ring has to move before it is worth redrawing the bubble that shows it. */
private const val PROGRESS_STEP = 0.01f
/** No persistent Room index and no unbounded retention of native file keys in UI memory. */
private const val MAX_MLS_STATES = 256
