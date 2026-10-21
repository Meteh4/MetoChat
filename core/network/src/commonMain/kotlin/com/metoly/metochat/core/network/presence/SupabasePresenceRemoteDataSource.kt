@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.presence

import com.metoly.metochat.core.network.presence.dto.DisconnectPresenceParams
import com.metoly.metochat.core.network.presence.dto.GetPeerPresenceParams
import com.metoly.metochat.core.network.presence.dto.HeartbeatPresenceParams
import com.metoly.metochat.core.network.presence.dto.MyPresenceSettingsDto
import com.metoly.metochat.core.network.presence.dto.OnlinePresenceDto
import com.metoly.metochat.core.network.presence.dto.PeerPresenceDto
import com.metoly.metochat.core.network.presence.dto.SetPresenceVisibilityParams
import com.metoly.metochat.core.network.realtime.RealtimeChannelSupervisor
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.realtime.Presence
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.track
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Combines three mechanisms so live presence stays fast without leaking protected timestamps,
 * blocked contacts, or multi-device transitions (ADR 0039):
 *
 * 1. `public.heartbeat_presence` / `public.disconnect_presence` manage per-client leases on
 *    `public.user_presence_leases`, stamp authoritative `last_seen_at`, and bound every online
 *    state with a finite `lease_expires_at` TTL.
 * 2. `inbox:<userId>` (`presence_changed`) + `public.get_my_online_peers()` deliver privacy- and
 *    reciprocity-filtered transitions across `'everyone'` and `'friends'` audiences.
 * 3. `online-users` Realtime Presence tracks `[userId]` only while `trackSelf` is `true`
 *    (`visibility = 'everyone'`), backed by matching `realtime.messages` RLS policies.
 */
internal class SupabasePresenceRemoteDataSource(
    private val supabase: SupabaseClient,
    private val realtime: RealtimeChannelSupervisor,
    private val sharedChannels: SharedRealtimeChannels,
) : PresenceRemoteDataSource {

    override fun onlineUserIds(userId: String, trackSelf: Boolean): Flow<Set<String>> = channelFlow {
        val presenceKey = Uuid.random().toString()
        val present = mutableMapOf<String, String>()
        val lock = Mutex()
        realtime.hold(
            channelId = ONLINE_USERS_TOPIC,
            configure = {
                isPrivate = true
                presence { key = presenceKey }
            },
            attach = { channel ->
                launch(start = CoroutineStart.UNDISPATCHED) {
                    channel.presenceChangeFlow().collect { action ->
                        val snapshot = lock.withLock {
                            action.leaves.keys.forEach(present::remove)
                            action.joins.forEach { (key, presence) ->
                                presence.userId()?.let { present[key] = it }
                            }
                            present.values.toSet()
                        }
                        send(snapshot)
                    }
                }
                launch {
                    channel.status.collect { status ->
                        if (status == RealtimeChannel.Status.SUBSCRIBED) {
                            if (trackSelf) {
                                channel.track(OnlinePresenceDto(userId = userId))
                            }
                        } else {
                            val hadEntries = lock.withLock { present.isNotEmpty().also { present.clear() } }
                            if (hadEntries) send(emptySet())
                        }
                    }
                }
            },
        )
    }.conflate()

    override fun observePresenceSignals(userId: String): Flow<String?> {
        val topic = RealtimeTopics.inbox(userId)
        val targeted = sharedChannels
            .broadcasts(topic, RealtimeTopics.PRESENCE_CHANGED)
            .map { json -> json.jsonObject[RealtimeTopics.USER_ID_KEY]?.jsonPrimitive?.contentOrNull }
        val rejoins = sharedChannels
            .signals(topic, RealtimeTopics.CONVERSATIONS_CHANGED)
            .map<Unit, String?> { null }
        return merge(targeted, rejoins)
    }

    override suspend fun heartbeatPresence(ttlSeconds: Int, clientId: String): Instant =
        supabase.postgrest
            .rpc(
                RPC_HEARTBEAT_PRESENCE,
                HeartbeatPresenceParams(ttlSeconds = ttlSeconds, clientId = clientId),
            )
            .decodeAs<Instant>()

    override suspend fun disconnectPresence(clientId: String?) {
        supabase.postgrest.rpc(
            RPC_DISCONNECT_PRESENCE,
            DisconnectPresenceParams(clientId = clientId),
        )
    }

    override suspend fun getMyPresenceSettings(): MyPresenceSettingsDto? =
        supabase.postgrest
            .rpc(RPC_GET_MY_PRESENCE_SETTINGS)
            .decodeList<MyPresenceSettingsDto>()
            .firstOrNull()

    override suspend fun setPresenceVisibility(visibility: String): String =
        supabase.postgrest
            .rpc(RPC_SET_PRESENCE_VISIBILITY, SetPresenceVisibilityParams(visibility = visibility))
            .decodeAs<String>()

    override suspend fun getPeerPresence(userIds: List<String>): List<PeerPresenceDto> {
        if (userIds.isEmpty()) return emptyList()
        return supabase.postgrest
            .rpc(RPC_GET_PEER_PRESENCE, GetPeerPresenceParams(userIds = userIds.distinct()))
            .decodeList<PeerPresenceDto>()
    }

    override suspend fun getMyOnlinePeers(): List<PeerPresenceDto> =
        supabase.postgrest
            .rpc(RPC_GET_MY_ONLINE_PEERS)
            .decodeList<PeerPresenceDto>()

    private fun Presence.userId(): String? = state[USER_ID_KEY]?.jsonPrimitive?.contentOrNull

    private companion object {
        const val ONLINE_USERS_TOPIC = "online-users"
        const val USER_ID_KEY = "user_id"
        const val RPC_HEARTBEAT_PRESENCE = "heartbeat_presence"
        const val RPC_DISCONNECT_PRESENCE = "disconnect_presence"
        const val RPC_GET_MY_PRESENCE_SETTINGS = "get_my_presence_settings"
        const val RPC_SET_PRESENCE_VISIBILITY = "set_presence_visibility"
        const val RPC_GET_PEER_PRESENCE = "get_peer_presence"
        const val RPC_GET_MY_ONLINE_PEERS = "get_my_online_peers"
    }
}
