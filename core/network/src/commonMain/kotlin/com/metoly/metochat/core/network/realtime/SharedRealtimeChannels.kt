@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcast.BroadcastPayload
import io.github.jan.supabase.realtime.broadcast.RealtimeBroadcast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Reference-counted pool of **private Broadcast** channels.
 *
 * supabase-kt keeps one channel per topic, so independent users of a topic (the messages and the
 * typing indicator of a chat) share one channel here. A topic is held through
 * [RealtimeChannelSupervisor], which replaces the channel whenever it stops being joined, while at
 * least one flow of the pool is collected, and for [linger] after the last one stops. Leaving a
 * chat and opening it again (or a screen that pauses its flows for a moment) therefore reuses the
 * joined channel instead of leaving and joining again.
 *
 * Users never see the channels themselves: events are relayed from whichever channel is current,
 * so a replacement is invisible to them, apart from the signal [signals] emits on every join.
 * (Channels that carry Postgres Changes cannot be shared like this, because their filters are
 * fixed at join time; see [tableChangeSignals].)
 *
 * Requires Realtime Authorization policies on `realtime.messages` for each topic.
 */
internal class SharedRealtimeChannels(
    private val supervisor: RealtimeChannelSupervisor,
    private val linger: Duration = DEFAULT_LINGER,
) {

    private class Entry(val topic: BroadcastTopic) {
        var users: Int = 0
        var holder: Job? = null
        var stopping: Job? = null

        /** Events of the current channel. Only users collecting at the time receive them. */
        val broadcasts = MutableSharedFlow<RealtimeBroadcast>(extraBufferCapacity = BROADCAST_BUFFER)

        /** How many times a channel of the topic joined. */
        val joins = MutableStateFlow(0L)

        /** The channel that joined last (it may have left since; check its status). */
        val joined = MutableStateFlow<RealtimeChannel?>(null)
    }

    private val log = Logger.withTag("SharedRealtimeChannels")

    /** Lives as long as the Supabase client (Koin single). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val entries = HashMap<String, Entry>()

    /** The JSON payloads of every [event] broadcast on [topic], while collected. */
    fun broadcasts(topic: BroadcastTopic, event: String): Flow<JsonElement> = held(topic) { entry ->
        entry.broadcasts
            .filter { it.event == event }
            .mapNotNull { (it.payload as? BroadcastPayload.Json)?.value }
    }

    /**
     * Emits [Unit] for every [event] broadcast on [topic] and every time a channel of the topic
     * joins (also at once when it is joined already). Events are not replayed after a reconnection
     * or a replaced channel, so callers refetch on each signal. Signals are conflated. [accept]
     * filters events by their JSON payload.
     */
    fun signals(
        topic: BroadcastTopic,
        event: String,
        accept: (JsonElement) -> Boolean = { true },
    ): Flow<Unit> = held(topic) { entry ->
        merge(
            entry.joins.filter { it > 0 }.map { },
            entry.broadcasts
                .filter { broadcast ->
                    val payload = (broadcast.payload as? BroadcastPayload.Json)?.value
                    broadcast.event == event && (payload == null || accept(payload))
                }
                .map { },
        )
    }.buffer(Channel.CONFLATED)

    /**
     * Broadcasts [payload] as [event] on [topic] if the topic is held and its channel currently
     * joined. Returns whether it was handed to the socket. Never falls back to HTTP: the callers'
     * signals are ephemeral and worthless when late.
     */
    suspend fun broadcastIfJoined(topic: BroadcastTopic, event: String, payload: JsonElement): Boolean {
        val channel = lock.withLock { entries[topic.name]?.joined?.value }
            ?.takeIf { it.status.value == RealtimeChannel.Status.SUBSCRIBED }
            ?: return false
        return suspendRunCatching { channel.broadcast(event, BroadcastPayload.Json(payload)) }
            .onFailure { error -> log.w(error) { "Broadcast of '$event' on '${topic.name}' failed" } }
            .isSuccess
    }

    /** Holds [topic] while the returned flow is collected. */
    private fun <T> held(topic: BroadcastTopic, content: (Entry) -> Flow<T>): Flow<T> = flow {
        val entry = acquire(topic)
        try {
            emitAll(content(entry))
        } finally {
            withContext(NonCancellable) { release(entry) }
        }
    }

    private suspend fun acquire(topic: BroadcastTopic): Entry = lock.withLock {
        val entry = entries.getOrPut(topic.name) { Entry(topic) }
        check(entry.topic == topic) { "Topic '${topic.name}' is used with different events" }
        entry.users++
        entry.stopping?.cancel()
        entry.stopping = null
        if (entry.holder == null) entry.holder = scope.launch { hold(entry) }
        entry
    }

    private suspend fun release(entry: Entry) = lock.withLock {
        if (--entry.users > 0) return@withLock
        entry.stopping = scope.launch {
            delay(linger)
            lock.withLock {
                // Acquired again meanwhile (and this job was canceled too late).
                if (entry.users > 0) return@withLock
                entries.remove(entry.topic.name)
                // Leaving runs in the holder; a new holder of the topic waits for it to finish.
                entry.holder?.cancel()
                entry.holder = null
            }
        }
    }

    private suspend fun hold(entry: Entry): Nothing = supervisor.hold(
        channelId = entry.topic.name,
        configure = { isPrivate = true },
        attach = { channel ->
            for (event in entry.topic.events) {
                // UNDISPATCHED: listening before the channel joins.
                launch(start = CoroutineStart.UNDISPATCHED) {
                    channel.broadcastFlow(event).collect { entry.broadcasts.emit(it) }
                }
            }
        },
        onJoined = { channel ->
            entry.joined.value = channel
            entry.joins.update { it + 1 }
        },
    )

    private companion object {
        val DEFAULT_LINGER: Duration = 15.seconds
        const val BROADCAST_BUFFER = 64
    }
}
