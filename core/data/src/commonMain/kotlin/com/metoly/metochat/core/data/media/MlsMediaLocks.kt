@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlinx.coroutines.sync.Mutex

/**
 * One injected lock set for every writer and deleter of the MLS media cache. The image loader
 * and the offline downloader use the same target and scratch filenames; a repository-local
 * mutex would permit two decryptions (or a delete) to race over those files. Stripe by path to
 * avoid retaining unbounded chat paths in a global lock map.
 */
internal class MlsMediaLocks {
    private val locks = Array(64) { Mutex() }

    fun forPath(path: String): Mutex = locks[(path.hashCode() and Int.MAX_VALUE) % locks.size]
}
