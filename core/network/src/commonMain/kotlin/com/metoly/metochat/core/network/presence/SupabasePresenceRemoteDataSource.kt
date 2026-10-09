package com.metoly.metochat.core.network.presence

import com.metoly.metochat.core.network.presence.dto.OnlinePresenceDto
import com.metoly.metochat.core.network.realtime.RealtimeChannelSupervisor
import io.github.jan.supabase.realtime.Presence
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.presenceChangeFlow
import io.github.jan.supabase.realtime.track
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Every connection joins the private `online-users` channel with its own random presence key and
 * tracks `{ "user_id": ... }`. Keys are per connection, so a user stays online while any of their
 * devices is connected. Requires the Realtime Authorization policies of the
 * `social_graph_and_conversations` migration.
 */
internal class SupabasePresenceRemoteDataSource(
    private val realtime: RealtimeChannelSupervisor,
) : PresenceRemoteDataSource {

    override fun onlineUserIds(userId: String): Flow<Set<String>> = channelFlow<Set<String>> {
        val presenceKey = Uuid.random().toString()
        // presence key -> user id; guarded because two collectors update it.
        val present = mutableMapOf<String, String>()
        val lock = Mutex()
        // Replaced by the supervisor whenever it stops being joined (see RealtimeChannelSupervisor).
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
                            action.joins.forEach { (key, presence) -> presence.userId()?.let { present[key] = it } }
                            present.values.toSet()
                        }
                        send(snapshot)
                    }
                }
                launch {
                    channel.status.collect { status ->
                        if (status == RealtimeChannel.Status.SUBSCRIBED) {
                            // (Re)announce after every join; the server forgets us on disconnect.
                            channel.track(OnlinePresenceDto(userId = userId))
                        } else {
                            // A (new) join delivers the full state again; drop what may be stale.
                            val hadEntries = lock.withLock { present.isNotEmpty().also { present.clear() } }
                            if (hadEntries) send(emptySet())
                        }
                    }
                }
            },
        )
    }.conflate()

    private fun Presence.userId(): String? = state[USER_ID_KEY]?.jsonPrimitive?.contentOrNull

    private companion object {
        const val ONLINE_USERS_TOPIC = "online-users"
        const val USER_ID_KEY = "user_id"
    }
}
