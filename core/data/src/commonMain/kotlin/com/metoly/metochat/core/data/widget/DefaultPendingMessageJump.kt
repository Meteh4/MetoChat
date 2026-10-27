@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.domain.widget.PendingMessageJump
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update

/** In-memory, one-slot-per-conversation implementation of [PendingMessageJump]. */
internal class DefaultPendingMessageJump : PendingMessageJump {

    private data class Jump(val sequence: Long, val messageId: String)

    /** The counter lives in the state so every [request] is atomic, without a racy side variable. */
    private data class State(val jumps: Map<String, Jump> = emptyMap(), val nextSequence: Long = 0L)

    private val state = MutableStateFlow(State())

    override fun observe(conversationId: String): Flow<String> = state
        .map { current -> current.jumps[conversationId] }
        // A new sequence makes even a repeated tap on the same message a distinct event; `null`
        // after consume is also distinct, so the collector stops without re-emitting.
        .distinctUntilChanged()
        .mapNotNull { jump -> jump?.messageId }

    override fun request(conversationId: String, messageId: String) {
        state.update { current ->
            val kept = current.jumps + (conversationId to Jump(current.nextSequence, messageId))
            // A link for a conversation that never opens (deleted meanwhile, session expired)
            // must not sit in memory forever. Keep the newest few and drop the oldest request.
            val bounded = if (kept.size <= MAX_TRACKED) {
                kept
            } else {
                kept.entries.sortedByDescending { it.value.sequence }.take(MAX_TRACKED)
                    .associate { it.key to it.value }
            }
            State(jumps = bounded, nextSequence = current.nextSequence + 1)
        }
    }

    override fun consume(conversationId: String): String? {
        val previous = state.getAndUpdate { current -> current.copy(jumps = current.jumps - conversationId) }
        return previous.jumps[conversationId]?.messageId
    }

    private companion object {
        const val MAX_TRACKED: Int = 8
    }
}
