@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

/**
 * The position of a playing sound, smooth between the player's own position samples (ADR 0031).
 *
 * The players report their position at their own pace and precision: ExoPlayer (Android) reports
 * milliseconds every few milliseconds, while the iOS player (AVPlayer) reports **whole seconds**
 * — `AudioPlayer.currentPosition()` computes `CMTime.value / CMTime.timescale` with integer
 * division — once a second. Reading such a clock tick by tick moves a seek bar in steps a second
 * apart. So the position runs on the monotonic clock's 1x pace here, and the player's samples are
 * only the *bounds* of what is possible: the position is `sample + lead + min(elapsed, cap)`, the
 * sample's step onto the position plus the lead the position had over it plus the time since,
 * never past one sample step ([EXTRAPOLATION_CAP_MILLIS]) — where a truly stuck player's clock
 * would leave the sound. Every accepted sample re-anchors the position, so a stall or clock drift
 * is corrected within one sample step of the player resuming, and the correction lands exactly
 * where the smooth position already is: no visible jump, backwards or forwards.
 *
 * A sample changes for one of two reasons, and the difference matters only for the lead:
 * the sound played on across a second boundary — a **step**, where the sample is the position's
 * floor and the lead is its remainder (~0 for a whole-second-boundary step, as on iOS) — or a
 * seek landed. [seekTo] therefore remembers the sample read before the seek and keeps ignoring
 * reads of it (the player reports the old position until the seek lands) while the position runs
 * on from the target; the first other read lands it with the lead it then has: the target's
 * remainder over the sample. A [reset] sound is a seek to its start.
 *
 * The position never moves on its own except at 1x while the sound plays: a paused or buffering
 * span is held out of it ([hold], [tick] with `isAdvancing = false`), and only [seekTo] or
 * [reset] take it elsewhere.
 */
internal class AudioProgressClock {

    /** The smooth position in milliseconds. */
    var positionMillis: Long = 0L
        private set

    /** The last accepted player sample; `null` until one is accepted. */
    private var sampleMillis: Long? = null

    /** When [sampleMillis] was accepted, in the caller's monotonic milliseconds. */
    private var sampleAtMillis: Long = 0L

    /** The lead the position had over [sampleMillis] when it was accepted. */
    private var leadMillis: Long = 0L

    /** Whether a seek (or a new sound) waits for the player's clock to move from its old read. */
    private var awaitsLanding: Boolean = false

    /** The pre-seek sample read that is ignored while [awaitsLanding]; `null` ignores none. */
    private var staleSampleMillis: Long? = null

    /** The previous [tick] / [hold] moment, for a player that reports no samples at all. */
    private var lastTickMillis: Long = 0L

    /** A new sound starts at [positionMillis]; its first sample lands it there. */
    fun reset(positionMillis: Long, nowMillis: Long) {
        this.positionMillis = positionMillis.coerceAtLeast(0L)
        sampleMillis = null
        awaitsLanding = true
        staleSampleMillis = null
        lastTickMillis = nowMillis
        rebase(nowMillis)
    }

    /** The sound goes to [targetMillis]; the position runs on from there until the seek lands. */
    fun seekTo(targetMillis: Long, nowMillis: Long) {
        positionMillis = targetMillis.coerceAtLeast(0L)
        awaitsLanding = true
        staleSampleMillis = sampleMillis
        lastTickMillis = nowMillis
        rebase(nowMillis)
    }

    /** Paused or buffering: the position stays, and this span is never counted as played. */
    fun hold(nowMillis: Long) {
        lastTickMillis = nowMillis
        rebase(nowMillis)
    }

    /**
     * One tick of the playing loop: absorbs [sampleMillis] (`null` when the player reports none)
     * and, when [isAdvancing], runs the position on at 1x. [durationMillis] bounds it
     * (0 when unknown).
     */
    fun tick(nowMillis: Long, sampleMillis: Long?, isAdvancing: Boolean, durationMillis: Long) {
        if (sampleMillis != null) absorbSample(sampleMillis, nowMillis)
        val sample = this.sampleMillis
        positionMillis = when {
            !isAdvancing -> positionMillis
            sample != null -> {
                val elapsed = (nowMillis - sampleAtMillis).coerceAtLeast(0L)
                val cap = (EXTRAPOLATION_CAP_MILLIS - leadMillis).coerceAtLeast(0L)
                sample + leadMillis + minOf(elapsed, cap)
            }
            // No player sample at all (the platform reports none yet): 1x off the tick clock.
            else -> positionMillis + (nowMillis - lastTickMillis).coerceIn(0L, MAX_TICK_MILLIS)
        }
        if (!isAdvancing) hold(nowMillis)
        lastTickMillis = nowMillis
        if (durationMillis > 0) positionMillis = positionMillis.coerceIn(0L, durationMillis)
    }

    private fun absorbSample(sampleMillis: Long, nowMillis: Long) {
        if (awaitingLanding) {
            if (sampleMillis == staleSampleMillis) return
            awaitingLanding = false
            staleSampleMillis = null
            this.sampleMillis = sampleMillis
            sampleAtMillis = nowMillis
            leadMillis = positionMillis - sampleMillis
            return
        }
        if (sampleMillis == this.sampleMillis) return
        // A step: the sample moved on with the sound, so it is the position's floor now.
        this.sampleMillis = sampleMillis
        sampleAtMillis = nowMillis
        leadMillis = 0L
    }

    /** The anchor the position extrapolates from starts here, at its current value. */
    private fun rebase(nowMillis: Long) {
        sampleAtMillis = nowMillis
        leadMillis = positionMillis - (sampleMillis ?: 0L)
    }

    private companion object {
        /**
         * The most the position runs ahead of a frozen sample. One second: the iOS clock's
         * whole-second steps never leave the sound further behind than that.
         */
        const val EXTRAPOLATION_CAP_MILLIS = 1_000L

        /** The most one tick counts for a player that reports no samples (a janky frame). */
        const val MAX_TICK_MILLIS = 250L
    }
}
