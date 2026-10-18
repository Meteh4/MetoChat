@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/** An equality filter (`column=eq.value`) for a Postgres Changes subscription. */
@Serializable
internal data class TableFilter(val column: String, val value: String)

/**
 * Emits [Unit] whenever a row of `public.[table]` matching any of [filters] is inserted, updated or
 * deleted (Postgres Changes, RLS-checked per subscriber), and every time the channel joins,
 * because events are not replayed after a reconnection. Callers refetch on each signal.
 *
 * Each collection holds its own channel (supabase-kt reuses channels by topic and the filters are
 * fixed at join time, so channels cannot be shared). [RealtimeChannelSupervisor] replaces it
 * whenever it stops being joined, and leaves it when collection stops.
 */
internal fun RealtimeChannelSupervisor.tableChangeSignals(
    channelPrefix: String,
    table: String,
    filters: List<TableFilter>,
): Flow<Unit> = channelFlow {
    hold(
        channelId = "$channelPrefix:${Uuid.random()}",
        attach = { channel ->
            // Filters are registered now, before the channel joins.
            val changes = filters.map { tableFilter ->
                channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                    this.table = table
                    filter(tableFilter.column, FilterOperator.EQ, tableFilter.value)
                }
            }
            launch { merge(*changes.toTypedArray()).collect { send(Unit) } }
        },
        onJoined = { send(Unit) },
    )
}.buffer(Channel.CONFLATED)
