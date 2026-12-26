@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.typing

import kotlin.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/**
 * Turns composer edits (`true` = the field has text) into the typing signals to broadcast:
 *
 * - `true` on the first edit, repeated every [heartbeat] while edits keep coming, so receivers
 *   (which forget a typist after `TypingTimings.EXPIRY`) keep showing the indicator;
 * - `false` [idle] after the last edit, or at once when the field becomes empty (e.g. sent).
 *
 * At most one signal per [heartbeat] is produced while typing (rate limit, PROJECT_RULES §8.5).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<Boolean>.toTypingSignals(idle: Duration, heartbeat: Duration): Flow<Boolean> =
    transformLatest { hasText ->
        if (hasText) {
            emit(true)
            delay(idle)
        }
        emit(false)
    }
        .distinctUntilChanged()
        .transformLatest { isTyping ->
            if (isTyping) {
                while (true) {
                    emit(true)
                    delay(heartbeat)
                }
            } else {
                emit(false)
            }
        }
