package com.metoly.metochat.core.network.realtime

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlin.uuid.Uuid
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** An equality filter (`column=eq.value`) for a Postgres Changes subscription. */
@Serializable
internal data class TableFilter(val column: String, val value: String)

/**
 * Emits [Unit] whenever a row of `public.[table]` matching any of [filters] is inserted, updated or
 * deleted (Postgres Changes, RLS-checked per subscriber), and every time the channel becomes
 * SUBSCRIBED, because events are not replayed after a reconnection. Callers refetch on each signal.
 *
 * Each collection uses its own channel (supabase-kt reuses channels by topic, so a shared topic
 * would let one collector tear down another's subscription). The channel is removed when
 * collection stops; removal runs in [NonCancellable] so a restarted collection never races it.
 */
internal fun SupabaseClient.tableChangeSignals(
    channelPrefix: String,
    table: String,
    filters: List<TableFilter>,
): Flow<Unit> = channelFlow {
    val channel = realtime.channel("$channelPrefix:${Uuid.random()}")
    try {
        val changes = filters.map { tableFilter ->
            channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                this.table = table
                filter(tableFilter.column, FilterOperator.EQ, tableFilter.value)
            }
        }
        launch { merge(*changes.toTypedArray()).collect { send(Unit) } }
        launch {
            channel.status
                .filter { it == RealtimeChannel.Status.SUBSCRIBED }
                .collect { send(Unit) }
        }
        channel.subscribe()
        awaitCancellation()
    } finally {
        withContext(NonCancellable) { realtime.removeChannel(channel) }
    }
}.buffer(Channel.CONFLATED)
