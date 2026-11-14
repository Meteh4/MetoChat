@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import co.touchlab.kermit.Logger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Work whose lifetime is the owner's, and which therefore must stop before the owner's data is erased (P01-028).
 *
 * The erase runs inside the collector that observes the session, so a repository halfway through a page load, a decrypt or a media sweep is still running while the
 * tables are cleared. Cancelling it is not enough on its own: **cancellation is cooperative**, so the erase has to wait for the work to actually finish, and has to
 * notice when it does not.
 */
internal interface OwnerWork {

    /** Registers a job to be cancelled and awaited before the next erase touches any data. */
    fun track(job: Job)

    /**
     * Registers work that can be started again for the owner that follows.
     *
     * This is the half an erase forces: cancelling an observer that never restarts does not protect the next account, it removes a feature from it. A restartable
     * registration is a factory — start, cancel, start again — rather than a job, because the job the erase cancels is by definition finished afterwards (P01-028).
     */
    fun trackRestartable(work: RestartableWork) = Unit

    /**
     * A registry for implementations that track nothing. **"Tracks nothing" is not "runs nothing"**: restartable work is still started here, because a caller that
     * registered it expected it to run. Only the tracking is skipped, which is exactly the difference between a fake and a device.
     */
    companion object {
        val None: OwnerWork = object : OwnerWork {
            override fun track(job: Job) = Unit

            override fun trackRestartable(work: RestartableWork) {
                work.start()
            }
        }
    }
}

/** Owner-scoped work that survives an erase by being started again once the new owner is active (P01-028). */
internal fun interface RestartableWork {

    fun start(): Job
}

/**
 * The default [OwnerWork]: a list of jobs, cancelled together and awaited under a deadline.
 *
 * The deadline is the honest part of "awaited to the extent supported" (P01-028): a job that ignores cancellation — a `finally` block that does not cooperate, a
 * blocking driver call — would otherwise hang a sign-out forever. When the deadline is missed, [cancelAndAwait] answers `false` and the erase is treated as failed,
 * because work that is still running may still write.
 */
internal class OwnerWorkRegistry(
    private val limit: Duration = DEFAULT_LIMIT,
) : OwnerWork {

    private val log = Logger.withTag("OwnerWorkRegistry")
    private val tracked = MutableStateFlow<List<Job>>(emptyList())
    private val restartable = MutableStateFlow<List<RestartableWork>>(emptyList())
    private val running = MutableStateFlow<List<Job>>(emptyList())

    override fun track(job: Job) {
        // Finished jobs are dropped as they are noticed: a registry that only grows would make every erase wait on work that ended hours ago.
        tracked.value = (tracked.value.filter { it.isActive } + job)
    }

    /**
     * Cancels every tracked job and waits for them to finish. `true` when all of them did, `false` when the deadline ran out first.
     *
     * The list is emptied before the wait, so a job that finishes after a failed wait is not joined twice, and new work registered during the erase belongs to the
     * next owner rather than being cancelled by this one.
     */
    suspend fun cancelAndAwait(): Boolean {
        val running = tracked.value.filter { it.isActive }
        tracked.value = emptyList()
        if (running.isEmpty()) return true
        running.forEach { it.cancel() }
        val finished = withTimeoutOrNull(limit) {
            running.joinAll()
            true
        }
        if (finished == null) {
            log.w { "Owner-scoped work did not stop within $limit; the erase cannot be trusted while it runs" }
            return false
        }
        return true
    }

    override fun trackRestartable(work: RestartableWork) {
        restartable.value += work
        running.value += work.start()
    }

    /**
     * Starts every restartable registration again, for the owner that has just become active. Called after the handover, never before: work started earlier would be
     * work started against a store that is still being erased.
     */
    fun restartAll() {
        if (restartable.value.isEmpty()) return
        running.value = restartable.value.map { it.start() }
    }

    internal companion object {
        /** Long enough for a decrypt to unwind, short enough that a stuck one is reported rather than hidden behind a spinner. */
        val DEFAULT_LIMIT: Duration = 2.seconds
    }
}
