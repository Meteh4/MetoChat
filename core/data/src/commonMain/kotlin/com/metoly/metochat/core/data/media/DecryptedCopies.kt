@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * The decrypted copies of protected media the cache holds, and how long it may keep them (P06-017).
 *
 * `downloadsDirectory()` holds **plaintext**: what an image loader needed in order to draw a sealed photo or a sealed
 * video's poster frame (`SupabaseMediaRepository.downloadToCache`). Two actions already empty it — signing out (or
 * switching accounts) and the storage screen's "free the space" — and both were added because the plaintext used to
 * outlive the account it belonged to. Neither helps a device that stays signed in and never frees space: there the copy
 * lived until the OS evicted the cache, which for a cache the app keeps reading may be never.
 *
 * [MAX_AGE] is a **security bound, not a cache-tuning knob**: the longest a decrypted copy of a protected object may sit
 * on a device with nothing reading it. Seven days sits far outside any single session of drawing and far inside the life
 * of a conversation; changing it is a policy decision that belongs in the roadmap, not in a build flag.
 *
 * Per-conversation eviction — the copy leaving with the conversation's local records — is **not** implemented here: it
 * has no trigger until the client media path deletes those records (P06-011, P06-065). The age bound does not depend on
 * anything the user does, which is why it came first.
 */
internal object DecryptedCopyRetention {
    val MAX_AGE: Duration = 7.days

    /** Sweeps run at most this often, so a burst of downloads pays for one directory read rather than one each. */
    val SWEEP_INTERVAL: Duration = 1.hours
}

/**
 * Deletes the cache copies last written before [cutoffMillis] and returns how many entries went.
 *
 * The unit of eviction is the **entry** — the directory of one object's copies — and not an individual file: a sealed
 * download can leave a partial beside its target, and deleting half an entry is how a later read finds something that
 * looks complete. An entry survives while **any** file in it was written at or after the cutoff, and a copy that cannot
 * be dated is never offered by [LocalFileStore.entries], so it is never deleted here.
 */
internal suspend fun LocalFileStore.evictDecryptedCopiesOlderThan(cutoffMillis: Long, log: Logger): Int {
    val downloads = downloadsDirectory()
    val prefix = downloads.trimEnd('/') + "/"
    val newestWritePerEntry = entries(downloads, recursive = true)
        .groupBy { it.path.removePrefix(prefix).substringBefore('/') }
        .filterKeys { it.isNotEmpty() }
        .mapValues { (_, written) -> written.maxOf { it.modifiedAtMillis } }

    var deleted = 0
    for ((entry, newestWrite) in newestWritePerEntry) {
        if (newestWrite >= cutoffMillis) continue
        val path = prefix + entry
        suspendRunCatching { delete(path) }
            .onSuccess { deleted++ }
            .onFailure { log.w(it) { "Deleting the expired cache copy $path failed" } }
    }
    return deleted
}
