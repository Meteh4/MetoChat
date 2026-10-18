@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.common

import com.metoly.metochat.core.model.auth.AuthError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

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
            delay(ONE_SECOND_MILLIS.milliseconds)
        }
        onTick(0)
    }
}

/** Errors after which the resend button should cool down instead of inviting an immediate retry. */
internal fun AuthError.blocksResend(): Boolean =
    this == AuthError.RateLimited || this == AuthError.EmailSendLimitReached
