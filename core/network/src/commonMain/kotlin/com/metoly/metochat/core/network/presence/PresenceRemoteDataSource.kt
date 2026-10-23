@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.presence

import com.metoly.metochat.core.network.presence.dto.MyPresenceSettingsDto
import com.metoly.metochat.core.network.presence.dto.PeerPresenceDto
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Remote transport for live online presence, per-client server heartbeat leases (`last_seen_at` +
 * TTL), privacy-filtered peer reads, active peer seeding, and presence visibility settings
 * (ADR 0039).
 */
public interface PresenceRemoteDataSource {

    /**
     * Joins the global `online-users` Realtime Presence channel.
     *
     * When [trackSelf] is `true`, announces `[userId]` on join; when `false` (for example under
     * `'friends'` visibility), listens without broadcasting the caller's own presence globally.
     */
    public fun onlineUserIds(userId: String, trackSelf: Boolean = true): Flow<Set<String>>

    /**
     * Emits the affected user ID whenever the server broadcasts `presence_changed` on
     * `inbox:[userId]` (or `null` on channel (re)join so callers refresh all watched peers).
     */
    public fun observePresenceSignals(userId: String): Flow<String?>

    /**
     * Renews this client's presence lease for [ttlSeconds] under [clientId] and stamps
     * authoritative server `last_seen_at`.
     */
    public suspend fun heartbeatPresence(
        ttlSeconds: Int = PresenceLeaseDefaults.DEFAULT_LEASE_SECONDS,
        clientId: String = PresenceLeaseDefaults.DEFAULT_CLIENT_ID,
    ): Instant

    /**
     * Releases the active lease for [clientId] (or the current auth session when `null`) without
     * dropping other active devices signed into the same account offline.
     */
    public suspend fun disconnectPresence(clientId: String? = null)

    /** Returns the signed-in user's own visibility setting, `last_seen_at`, and `server_now`. */
    public suspend fun getMyPresenceSettings(): MyPresenceSettingsDto?

    /** Updates who may see the signed-in user's online status and `last_seen_at`. */
    public suspend fun setPresenceVisibility(visibility: String): String

    /** Batch-fetches privacy- and block-filtered presence rows for [userIds]. */
    public suspend fun getPeerPresence(userIds: List<String>): List<PeerPresenceDto>

    /** Fetches currently online peers across accepted friends and shared conversations. */
    public suspend fun getMyOnlinePeers(): List<PeerPresenceDto>
}

/** Default lease duration and client identifier for [PresenceRemoteDataSource]. */
public object PresenceLeaseDefaults {
    public const val DEFAULT_LEASE_SECONDS: Int = 90
    public const val DEFAULT_CLIENT_ID: String = "default"
}
