@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

import co.touchlab.kermit.Logger
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.RealtimeChannelBuilder
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Keeps Realtime channels joined for as long as they are held, whatever happens to them.
 *
 * supabase-kt (3.8) brings a channel back only while the channel stays registered and the socket
 * reconnects. It drops a channel for good, without telling anyone, in three cases.
 * - The server closes it (`phx_close`): the channel is unregistered and receives nothing more.
 * - A late `phx_close` of a channel left earlier arrives: it is routed by topic, so it closes the
 *   *new* channel of the same topic (the "updates stop until I reopen the chat" bug).
 * - An error arrives: with `maxAttempts = 1` (see `SupabaseClientFactory` and ADR 0007) the channel
 *   just becomes unsubscribed, instead of supabase-kt rejoining it inside its message loop.
 *
 * So a held channel is watched, and replaced by a fresh one whenever it is no longer joined and
 * nothing is bringing it back, with backoff. Every join (also of a replacement) calls `onJoined`,
 * where users refetch whatever they may have missed.
 *
 * Holding is exclusive per topic: a new holder of a topic waits until the previous one has left
 * the server channel, so the previous channel's `phx_close` can never close the new one.
 */
internal class RealtimeChannelSupervisor(
    private val supabase: SupabaseClient,
    private val timings: RealtimeTimings = RealtimeTimings(),
) : RealtimeConnection {

    private sealed interface Outcome {

        /** [reconnect] was called; a new channel joins at once. */
        data object Restarted : Outcome

        /** The channel was lost (or never joined); [wasStable] if it stayed joined for a while. */
        data class Lost(val wasStable: Boolean) : Outcome
    }

    private val log = Logger.withTag("RealtimeChannelSupervisor")

    /** Lives as long as the Supabase client (Koin single). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val topicLocks = TopicLocks()

    /** Incremented by [reconnect]: every held channel is replaced when it changes. */
    private val restarts = MutableStateFlow(0)

    override fun reconnect() {
        scope.launch {
            log.i { "Reconnecting the Realtime socket" }
            // Held channels see the socket go down and are replaced; their new channels connect again.
            supabase.realtime.disconnect()
            restarts.update { it + 1 }
        }
    }

    /**
     * Holds the channel [channelId] until canceled; never returns normally.
     *
     * @param configure configures every new channel (privacy, presence key, ...).
     * @param attach runs for every new channel before it joins and must not suspend: it launches
     *   the channel's collectors (and registers Postgres Changes filters) in the given scope, which
     *   is canceled when the channel is replaced.
     * @param onJoined runs every time the current channel (re)joins.
     */
    suspend fun hold(
        channelId: String,
        configure: RealtimeChannelBuilder.() -> Unit = {},
        attach: CoroutineScope.(RealtimeChannel) -> Unit = {},
        onJoined: suspend (RealtimeChannel) -> Unit = {},
    ): Nothing = topicLocks.withLock(channelId) { supervise(channelId, configure, attach, onJoined) }

    private suspend fun supervise(
        channelId: String,
        configure: RealtimeChannelBuilder.() -> Unit,
        attach: CoroutineScope.(RealtimeChannel) -> Unit,
        onJoined: suspend (RealtimeChannel) -> Unit,
    ): Nothing {
        var failures = 0
        while (true) {
            when (val outcome = runChannel(channelId, configure, attach, onJoined)) {
                Outcome.Restarted -> failures = 0
                is Outcome.Lost -> {
                    failures = if (outcome.wasStable) 1 else failures + 1
                    val wait = timings.retryDelay(failures)
                    log.i { "Channel '$channelId' is not joined; joining a new one in $wait" }
                    // A reconnect (e.g. the app returned to the foreground) ends the wait early.
                    val restartsSeen = restarts.value
                    withTimeoutOrNull(wait) { restarts.first { it != restartsSeen } }
                }
            }
        }
    }

    /** Runs one channel of [channelId] until it is lost or replaced, and leaves it. */
    private suspend fun runChannel(
        channelId: String,
        configure: RealtimeChannelBuilder.() -> Unit,
        attach: CoroutineScope.(RealtimeChannel) -> Unit,
        onJoined: suspend (RealtimeChannel) -> Unit,
    ): Outcome {
        val realtime = supabase.realtime
        // supabase-kt would hand out a registered channel again instead of creating a new one.
        realtime.subscriptions[TOPIC_PREFIX + channelId]?.let { leftover ->
            log.w { "Leaving a leftover channel '$channelId' first" }
            withContext(NonCancellable) { leave(leftover) }
        }
        val restartsSeen = restarts.value
        val channel = realtime.channel(channelId, configure)
        try {
            return coroutineScope {
                attach(channel)
                launch {
                    channel.status.collect { status ->
                        if (status == RealtimeChannel.Status.SUBSCRIBED) onJoined(channel)
                    }
                }
                launch {
                    try {
                        channel.subscribe()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        // The watchdog notices that it did not join.
                        log.w(error) { "Joining '$channelId' failed" }
                    }
                }
                val lost = async { awaitLoss(channel) }
                val restarted = async {
                    restarts.first { it != restartsSeen }
                    Outcome.Restarted
                }
                select {
                    lost.onAwait { it }
                    restarted.onAwait { it }
                }.also { coroutineContext.cancelChildren() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Channel '$channelId' failed" }
            return Outcome.Lost(wasStable = false)
        } finally {
            withContext(NonCancellable) { leave(channel) }
        }
    }

    /** Suspends until [channel] is lost: closed, abandoned, or not joined for too long. */
    private suspend fun awaitLoss(channel: RealtimeChannel): Outcome.Lost {
        val realtime = supabase.realtime
        var wasStable = false
        while (true) {
            // Closed by the server (or a late close of an older channel): never rejoined.
            if (realtime.subscriptions[channel.topic] !== channel) return Outcome.Lost(wasStable)

            val status = channel.status.value
            if (status == RealtimeChannel.Status.SUBSCRIBED) {
                val joinedAt: TimeMark = TimeSource.Monotonic.markNow()
                channel.status.first { it != RealtimeChannel.Status.SUBSCRIBED }
                if (joinedAt.elapsedNow() >= timings.stableAfter) wasStable = true
                continue
            }

            // Not joined. Joining or a reconnecting socket brings it back; on a connected socket an
            // unsubscribed channel stays so (it gave up after an error).
            val abandoned = status == RealtimeChannel.Status.UNSUBSCRIBED &&
                realtime.status.value == Realtime.Status.CONNECTED
            val patience = if (abandoned) timings.abandonedGrace else timings.joinTimeout
            withTimeoutOrNull(patience) { channel.status.first { it != status } }
                ?: return Outcome.Lost(wasStable)
        }
    }

    /**
     * Leaves [channel] on the server and unregisters it. Waits for the server's `phx_close`, so it
     * is handled while this channel is still registered and cannot close the next one.
     */
    private suspend fun leave(channel: RealtimeChannel) {
        val realtime = supabase.realtime
        fun isRegistered() = realtime.subscriptions[channel.topic] === channel

        try {
            if (isRegistered() && realtime.status.value == Realtime.Status.CONNECTED) {
                // Unsubscribed: the server has no channel to close (or it was closed already).
                val mayBeJoined = channel.status.value != RealtimeChannel.Status.UNSUBSCRIBED
                channel.unsubscribe()
                withTimeoutOrNull(timings.leaveTimeout) {
                    channel.status.first { it == RealtimeChannel.Status.UNSUBSCRIBED }
                }
                if (mayBeJoined) {
                    // The close unregisters the channel (supabase-kt offers no flow to await it).
                    withTimeoutOrNull(timings.closeTimeout) {
                        while (isRegistered()) delay(CLOSE_POLL_INTERVAL)
                    }
                }
                delay(timings.settleDelay)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Leaving '${channel.topic}' failed" }
        }
        // removeChannel removes whatever is registered under the topic: only while it is this one.
        if (isRegistered()) {
            try {
                realtime.removeChannel(channel)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.w(error) { "Removing '${channel.topic}' failed" }
            }
        }
    }

    private companion object {
        /** supabase-kt registers channel `x` under the topic `realtime:x`. */
        const val TOPIC_PREFIX = "realtime:"
        val CLOSE_POLL_INTERVAL = 25.milliseconds
    }
}
