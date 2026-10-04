package com.metoly.metochat.feature.auth.impl.ui.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Supabase allows one email per address per 60 s by default (Auth > Rate Limits). */
internal const val RESEND_COOLDOWN_SECONDS: Int = 60

private const val ONE_SECOND_MILLIS = 1_000L

/** Counts down from [seconds] to 0, reporting every tick. Cancels any previous countdown. */
internal fun CoroutineScope.launchCooldown(
    previous: Job?,
    seconds: Int = RESEND_COOLDOWN_SECONDS,
    onTick: (remainingSeconds: Int) -> Unit,
): Job {
    previous?.cancel()
    return launch {
        for (remaining in seconds downTo 1) {
            onTick(remaining)
            delay(ONE_SECOND_MILLIS)
        }
        onTick(0)
    }
}
