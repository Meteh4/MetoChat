@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.StoredMediaFile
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

/**
 * Identifies a file across messages: the same file forwarded into two chats is one download, and
 * both bubbles change together.
 */
internal val MediaSource.fileKey: String
    get() = when (this) {
        is MediaSource.Remote -> path
        is MediaSource.Local -> uri
    }

/**
 * The download state of the files a screen shows, one entry per file.
 *
 * Snapshot state, so a bubble reads only its own file's entry and a progress tick redraws that one
 * bubble: a list full of downloading media never recomposes as a whole. It lives as long as the
 * app rather than as long as a screen, so leaving a chat does not lose what its downloads achieved
 * and coming back shows the truth instead of asking again.
 */
@Stable
internal class MediaDownloads {

    private val states = mutableStateMapOf<String, MediaDownloadUi>()

    /**
     * The state of the file [source] points at. A file that is already on this device — one the
     * user picked and has not sent yet — needs no download and is ready as it is.
     */
    fun stateOf(source: MediaSource): MediaDownloadUi = when (source) {
        is MediaSource.Local -> MediaDownloadUi.Downloaded(source.uri)
        is MediaSource.Remote -> states[source.path] ?: MediaDownloadUi.NotDownloaded
    }

    /** A download of [key] starts: from here on the bubble shows a ring, and no second one begins. */
    fun begin(key: String) {
        states[key] = MediaDownloadUi.Downloading(null)
    }

    /**
     * How much of [key] arrived. A download reports every buffer it writes, so a tick too small to
     * move the ring is dropped here rather than written a thousand times for nothing (R-PERF-9);
     * the tick that finishes it always lands. A late report cannot undo a download that already
     * finished, and one for a file nobody is fetching is ignored.
     */
    fun progress(key: String, fraction: Float?) {
        val current = states[key] as? MediaDownloadUi.Downloading ?: return
        val previous = current.progress
        // A tick identical to the last one cannot move the ring. A snapshot-map write with an
        // equal value still builds a persistent-map builder for that entry, so skip it outright.
        if (previous == fraction) return
        // The first fraction a ring gets and the last one always land; those between have to be
        // worth a redraw.
        val movesTheRing = previous == null || fraction == null || fraction >= 1f || fraction - previous >= PROGRESS_STEP
        if (movesTheRing) states[key] = MediaDownloadUi.Downloading(fraction)
    }

    fun complete(key: String, localPath: String) {
        val current = states[key]
        if (current is MediaDownloadUi.Downloaded && current.localPath == localPath) return
        states[key] = MediaDownloadUi.Downloaded(localPath)
    }

    fun fail(key: String) {
        if (states[key] is MediaDownloadUi.Failed) return
        states[key] = MediaDownloadUi.Failed
    }

    /** Whether a download of [key] is running, so the same file is never fetched twice. */
    fun isBusy(key: String): Boolean = states[key] is MediaDownloadUi.Downloading

    /**
     * Mirrors what the device's store holds: a file that is there is ready, one that is not there
     * anymore is offered again. A download in flight is left alone — the store does not know about
     * it yet, and the download itself will report how it ended.
     *
     * The store emits on every media-table change, yet nearly every file still resolves to the same
     * local path. Only a real change is written: an equal value written into a snapshot map still
     * pays for a persistent-map builder per entry (F10), and would invalidate nothing anyway.
     */
    fun publish(stored: List<StoredMediaFile>) {
        val readyPaths = HashSet<String>(stored.size)
        // associate() used the last StoredMediaFile for a duplicate path. Walk backwards and keep
        // only that occurrence while updating state directly, without a temporary path→file map.
        for (index in stored.lastIndex downTo 0) {
            val file = stored[index]
            if (!readyPaths.add(file.path)) continue
            val current = states[file.path]
            val alreadyReady = current is MediaDownloadUi.Downloaded && current.localPath == file.localPath
            if (current !is MediaDownloadUi.Downloading && !alreadyReady) {
                states[file.path] = MediaDownloadUi.Downloaded(file.localPath)
            }
        }
        // Snapshot the keys before removal, but avoid toList().filter()'s second intermediate list.
        for (path in states.keys.toList()) {
            if (states[path] is MediaDownloadUi.Downloaded && path !in readyPaths) states.remove(path)
        }
    }
}

/** How far a ring has to move before it is worth redrawing the bubble that shows it. */
private const val PROGRESS_STEP = 0.01f
