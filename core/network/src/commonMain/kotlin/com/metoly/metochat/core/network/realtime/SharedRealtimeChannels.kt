package com.metoly.metochat.core.network.realtime

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcast.BroadcastPayload
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

/**
 * Reference-counted pool of **private Broadcast** channels.
 *
 * supabase-kt keeps one channel per topic, so two independent collectors of the same topic would
 * tear down each other's subscription. Here every topic is joined once, while at least one flow
 * created by [observe] is collected, and left when the last one stops. (Channels that carry
 * Postgres Changes cannot be shared like this, because their filters are fixed at join time; see
 * [tableChangeSignals].)
 *
 * Joining is owned by the pool, not by a collector, so cancelling one collector never interrupts
 * a join another collector is waiting for. The socket rejoins every channel after reconnecting;
 * collectors observe that through [RealtimeChannel.status].
 *
 * Requires Realtime Authorization policies on `realtime.messages` for each topic.
 */
internal class SharedRealtimeChannels(private val supabase: SupabaseClient) {

    private class Entry(val channel: RealtimeChannel, val joining: Job) {
        var users: Int = 0
    }

    private val log = Logger.withTag("SharedRealtimeChannels")

    /** Lives as long as the Supabase client (Koin single); only runs short join calls. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val entries = HashMap<String, Entry>()

    /**
     * Holds the channel [channelId] while collected and runs [block] with it. [block] usually
     * launches collectors of the channel's flows and returns; the flow completes only when
     * cancelled.
     */
    fun <T> observe(channelId: String, block: suspend ProducerScope<T>.(RealtimeChannel) -> Unit): Flow<T> =
        channelFlow {
            val channel = acquire(channelId)
            try {
                block(channel)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { release(channelId) }
            }
        }

    /**
     * Emits [Unit] for every [event] broadcast on [channelId] and whenever the channel becomes
     * SUBSCRIBED (events are not replayed after a reconnection, so callers refetch on each
     * signal). Signals are conflated. [accept] filters events by their JSON payload.
     */
    fun signals(
        channelId: String,
        event: String,
        accept: (JsonElement) -> Boolean = { true },
    ): Flow<Unit> = observe<Unit>(channelId) { channel ->
        launch {
            channel.broadcastFlow(event).collect { broadcast ->
                val payload = (broadcast.payload as? BroadcastPayload.Json)?.value
                if (payload == null || accept(payload)) send(Unit)
            }
        }
        launch {
            channel.status
                .filter { it == RealtimeChannel.Status.SUBSCRIBED }
                .collect { send(Unit) }
        }
    }.buffer(Channel.CONFLATED)

    /**
     * Broadcasts [payload] as [event] on [channelId] if the channel is held by a collector and
     * currently joined. Returns whether it was handed to the socket. Never falls back to HTTP:
     * the callers' signals are ephemeral and worthless when late.
     */
    suspend fun broadcastIfJoined(channelId: String, event: String, payload: JsonElement): Boolean {
        val channel = lock.withLock { entries[channelId]?.channel }
            ?.takeIf { it.status.value == RealtimeChannel.Status.SUBSCRIBED }
            ?: return false
        return suspendRunCatching { channel.broadcast(event, BroadcastPayload.Json(payload)) }
            .onFailure { error -> log.w(error) { "Broadcast of '$event' on '$channelId' failed" } }
            .isSuccess
    }

    private suspend fun acquire(channelId: String): RealtimeChannel = lock.withLock {
        val entry = entries.getOrPut(channelId) {
            val channel = supabase.realtime.channel(channelId) { isPrivate = true }
            val joining = scope.launch {
                suspendRunCatching { channel.subscribe() }
                    .onFailure { error -> log.w(error) { "Joining '$channelId' failed" } }
            }
            Entry(channel, joining)
        }
        entry.users++
        entry.channel
    }

    private suspend fun release(channelId: String) {
        lock.withLock {
            val entry = entries[channelId] ?: return
            entry.users--
            if (entry.users > 0) return
            entries.remove(channelId)
            entry.joining.cancel()
            // Inside the lock: until removed, supabase-kt would hand this channel to a new acquire.
            suspendRunCatching {
                val status = entry.channel.status.value
                if (status == RealtimeChannel.Status.SUBSCRIBING) entry.channel.unsubscribe()
                supabase.realtime.removeChannel(entry.channel)
            }.onFailure { error -> log.w(error) { "Leaving '$channelId' failed" } }
        }
    }
}
