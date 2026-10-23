@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.presence

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.keepListening
import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.presence.UserPresence
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.presence.PresenceLeaseDefaults
import com.metoly.metochat.core.network.presence.PresenceRemoteDataSource
import com.metoly.metochat.core.network.presence.dto.PeerPresenceDto
import kotlin.math.min
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates per-client foreground presence leases (`last_seen_at` + server TTL), clean
 * multi-device disconnects, own audience settings, active peer seeding, sub-second client lease
 * expiry checks, and server-clock-calibrated peer presence across all screens (ADR 0039).
 *
 * Key guarantees:
 * - **Fail-closed online badges**: [observeOnlineUserIds] emits exclusively server-verified entries
 *   from [peerCache] (`entry.presence.isOnline && visibility != NOBODY`). Unverified IDs arriving
 *   on the global `online-users` channel trigger an immediate batched `get_peer_presence` check
 *   and never flash green for blocked or restricted users.
 * - **Immediate `'friends'` seeding**: `get_my_online_peers` seeds all permitted online friends
 *   and conversation peers on session start, foreground entry, network recovery, `inbox` rejoin,
 *   and own visibility updates so conversation lists, friend pickers, and group rosters show
 *   accurate online badges without waiting to open an individual chat.
 * - **Multi-device non-flapping**: each repository instance owns a unique [clientId] passed to
 *   `heartbeat_presence` and `disconnect_presence`, so locking one device releases only that
 *   client's lease while any other open device stays online uninterrupted.
 * - **Sub-second lease expiry**: active peer leases carry server `lease_expires_at` calibrated into
 *   local [clock] time; when the earliest lease elapses, watched/online peers are re-verified
 *   immediately instead of waiting up to 60s for server `pg_cron` reconciliation.
 * - **Clock-skew calibration**: server responses carry `server_now`, translating server timestamps
 *   into local [clock] instants (`clientNow - serverNow`) so relative minute labels stay accurate
 *   even when the device OS clock is ahead of or behind PostgreSQL `now()`.
 */
internal class SupabasePresenceRepository(
    private val remote: PresenceRemoteDataSource,
    private val sessionRepository: SessionRepository,
    private val liveUpdates: LiveUpdatesRepository,
    private val network: NetworkMonitor,
    private val preferences: DevicePreferencesDataSource,
    private val applicationScope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val clientId: String = Uuid.random().toString(),
    private val heartbeatInterval: Duration = DEFAULT_HEARTBEAT_INTERVAL,
    private val leaseSeconds: Int = PresenceLeaseDefaults.DEFAULT_LEASE_SECONDS,
    private val mapError: (Throwable) -> PresenceError = { it.toPresenceError() },
) : PresenceRepository {

    private val log = Logger.withTag("PresenceRepository")

    private val _ownVisibility = MutableStateFlow(PresenceVisibility.Default)
    override fun observeOwnVisibility(): StateFlow<PresenceVisibility> = _ownVisibility.asStateFlow()

    /** Server-verified presence snapshots + calibrated lease expiry per peer ID. */
    private val peerCache = MutableStateFlow<Map<UserId, CachedPeerPresence>>(emptyMap())

    /** Offset (`clientClock.now() - serverNow`) applied to incoming server timestamps. */
    private val serverClockOffset = MutableStateFlow(Duration.ZERO)

    /** Reference count of active [observeUserPresence] collectors per peer ID. */
    private val watchedLock = Mutex()
    private val watchedCounts = LinkedHashMap<UserId, Int>()

    private var activeOwnerId: String? = null
    private var leaseActiveOnServer = false

    init {
        applicationScope.launch {
            sessionRepository.signedInUserId()
                .distinctUntilChanged()
                .collectLatest { userId ->
                    activeOwnerId = userId
                    peerCache.value = emptyMap()
                    serverClockOffset.value = Duration.ZERO
                    leaseActiveOnServer = false
                    if (userId == null) {
                        _ownVisibility.value = PresenceVisibility.Default
                        return@collectLatest
                    }

                    _ownVisibility.value = PresenceVisibility.fromWireValue(
                        preferences.getString(visibilityStorageKey(userId)),
                    )

                    coroutineScope {
                        launch {
                            refreshOwnVisibilityInternal(userId)
                            seedOnlinePeers(userId)
                            refreshAllWatchedPeers()
                        }
                        launch {
                            remote.observePresenceSignals(userId)
                                .keepListening(log, "presence signals")
                                .collect { changedUserId ->
                                    handlePresenceSignal(currentUserId = userId, changedUserId = changedUserId)
                                }
                        }
                        launch { observePeerLeaseExpirations(userId) }
                        launch {
                            combine(liveUpdates.isAppInForeground, network.isOnline) { inForeground, online ->
                                inForeground to online
                            }
                                .distinctUntilChanged()
                                .collectLatest { (inForeground, online) ->
                                    runForegroundLeaseLoop(
                                        userId = userId,
                                        inForeground = inForeground,
                                        online = online,
                                    )
                                }
                        }
                    }
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val globalChannelVerifiedFlow = combine(
        sessionRepository.signedInUserId(),
        network.isOnline,
        liveUpdates.isAppInForeground,
        _ownVisibility,
    ) { userId, online, inForeground, visibility ->
        if (userId == null || !online || visibility != PresenceVisibility.EVERYONE) {
            null
        } else {
            GlobalPresenceConfig(
                userId = userId,
                trackSelf = inForeground,
            )
        }
    }
        .distinctUntilChanged()
        .flatMapLatest { config ->
            if (config == null) flowOf(NoOneOnline) else globalChannelFlow(config)
        }
        .shareIn(applicationScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    override fun observeOnlineUserIds(): Flow<Set<UserId>> = combine(
        globalChannelVerifiedFlow,
        peerCache,
        _ownVisibility,
        network.isOnline,
    ) { _, cache, visibility, online ->
        if (!online || visibility == PresenceVisibility.NOBODY) {
            NoOneOnline
        } else {
            buildSet {
                for ((id, entry) in cache) {
                    if (entry.presence.isOnline) add(id)
                }
            }
        }
    }.distinctUntilChanged()

    override fun observeUserPresence(userId: UserId): Flow<UserPresence> = combine(
        observeOnlineUserIds(),
        peerCache,
        _ownVisibility,
    ) { onlineIds, cache, visibility ->
        if (visibility == PresenceVisibility.NOBODY) {
            UserPresence.hidden(userId)
        } else {
            val server = cache[userId]?.presence
            when {
                server != null -> server.copy(
                    isOnline = server.isOnline && userId in onlineIds,
                )
                else -> UserPresence.hidden(userId)
            }
        }
    }
        .onStart {
            val shouldFetch = registerWatcher(userId)
            if (shouldFetch) {
                applicationScope.launch { refreshPeers(listOf(userId)) }
            }
        }
        .onCompletion { unregisterWatcher(userId) }
        .distinctUntilChanged()

    override suspend fun refreshOwnVisibility(): AppResult<PresenceVisibility, PresenceError> {
        val userId = activeOwnerId ?: return AppResult.Failure(PresenceError.Unauthorized)
        return refreshOwnVisibilityInternal(userId)
    }

    override suspend fun setOwnVisibility(
        visibility: PresenceVisibility,
    ): EmptyResult<PresenceError> {
        val userId = activeOwnerId ?: return AppResult.Failure(PresenceError.Unauthorized)
        val previous = _ownVisibility.value
        _ownVisibility.value = visibility
        preferences.putString(visibilityStorageKey(userId), visibility.wireValue)

        return suspendRunCatching { remote.setPresenceVisibility(visibility.wireValue) }.fold(
            onSuccess = { confirmedWire ->
                val resolved = PresenceVisibility.fromWireValue(confirmedWire)
                if (activeOwnerId == userId) {
                    _ownVisibility.value = resolved
                    preferences.putString(visibilityStorageKey(userId), resolved.wireValue)
                    if (resolved == PresenceVisibility.NOBODY) {
                        peerCache.update { current ->
                            current.mapValues { (id, _) -> CachedPeerPresence.hidden(id) }
                        }
                    } else {
                        seedOnlinePeers(userId)
                        refreshAllWatchedPeers()
                    }
                }
                AppResult.Success(Unit)
            },
            onFailure = { cause ->
                val error = mapError(cause)
                log.w(cause) { "Updating presence visibility failed ($error); rolling back to $previous" }
                if (activeOwnerId == userId) {
                    _ownVisibility.value = previous
                    preferences.putString(visibilityStorageKey(userId), previous.wireValue)
                }
                AppResult.Failure(error)
            },
        )
    }

    override suspend fun disconnect(): EmptyResult<PresenceError> {
        if (activeOwnerId == null && !leaseActiveOnServer) return AppResult.Success(Unit)
        return withContext(NonCancellable) {
            suspendRunCatching { remote.disconnectPresence(clientId = clientId) }.fold(
                onSuccess = {
                    leaseActiveOnServer = false
                    AppResult.Success(Unit)
                },
                onFailure = { cause ->
                    log.w(cause) { "Disconnect presence RPC failed; server lease TTL will expire automatically" }
                    AppResult.Failure(mapError(cause))
                },
            )
        }
    }

    private suspend fun runForegroundLeaseLoop(
        userId: String,
        inForeground: Boolean,
        online: Boolean,
    ) {
        if (!inForeground) {
            if (leaseActiveOnServer && online) {
                disconnect()
            }
            return
        }
        if (!online) return

        // Seed permitted online peers and refresh watched peers on foreground entry / network recovery.
        seedOnlinePeers(userId)
        refreshAllWatchedPeers()
        while (activeOwnerId == userId) {
            suspendRunCatching {
                remote.heartbeatPresence(ttlSeconds = leaseSeconds, clientId = clientId)
            }
                .onSuccess { leaseActiveOnServer = true }
                .onFailure { cause -> log.w(cause) { "Presence heartbeat failed; retrying next tick" } }
            delay(heartbeatInterval)
        }
    }

    private suspend fun observePeerLeaseExpirations(ownerId: String) {
        combine(peerCache, network.isOnline, _ownVisibility) { cache, online, visibility ->
            if (!online || visibility == PresenceVisibility.NOBODY) {
                null
            } else {
                cache.values
                    .asSequence()
                    .filter { it.presence.isOnline }
                    .mapNotNull { it.leaseExpiresAt }
                    .minOrNull()
            }
        }
            .distinctUntilChanged()
            .collectLatest { earliestExpiry ->
                if (earliestExpiry == null || activeOwnerId != ownerId) return@collectLatest
                val remaining = (earliestExpiry - clock.now() + LEASE_EXPIRY_GRACE).coerceAtLeast(Duration.ZERO)
                delay(remaining)
                if (activeOwnerId != ownerId) return@collectLatest

                val now = maxOf(clock.now(), earliestExpiry)
                val dueIds = peerCache.value.values
                    .filter { it.presence.isOnline && it.leaseExpiresAt != null && it.leaseExpiresAt <= now }
                    .map { it.presence.userId }
                if (dueIds.isEmpty()) return@collectLatest

                // Optimistically expire due peers locally first so sudden crashes never linger if
                // re-querying fails, then immediately reconcile with the server in case another
                // silent heartbeat renewed the peer's lease.
                peerCache.update { current ->
                    val next = HashMap(current)
                    for (id in dueIds) {
                        val existing = next[id] ?: continue
                        if (existing.leaseExpiresAt != null && existing.leaseExpiresAt <= now) {
                            next[id] = existing.copy(
                                presence = existing.presence.copy(isOnline = false),
                                leaseExpiresAt = null,
                            )
                        }
                    }
                    next
                }
                refreshPeers(dueIds)
            }
    }

    private suspend fun handlePresenceSignal(currentUserId: String, changedUserId: String?) {
        when {
            changedUserId == null -> {
                refreshOwnVisibilityInternal(currentUserId)
                seedOnlinePeers(currentUserId)
                refreshAllWatchedPeers()
            }
            changedUserId == currentUserId -> {
                refreshOwnVisibilityInternal(currentUserId)
                seedOnlinePeers(currentUserId)
                refreshAllWatchedPeers()
            }
            else -> refreshPeers(listOf(UserId(changedUserId)))
        }
    }

    private suspend fun refreshOwnVisibilityInternal(
        userId: String,
    ): AppResult<PresenceVisibility, PresenceError> =
        suspendRunCatching { remote.getMyPresenceSettings() }.fold(
            onSuccess = { dto ->
                recordServerTime(dto?.serverNow)
                val resolved = PresenceVisibility.fromWireValue(dto?.visibility)
                if (activeOwnerId == userId) {
                    _ownVisibility.value = resolved
                    preferences.putString(visibilityStorageKey(userId), resolved.wireValue)
                }
                AppResult.Success(resolved)
            },
            onFailure = { cause ->
                val error = mapError(cause)
                log.w(cause) { "Refreshing own presence settings failed ($error)" }
                AppResult.Failure(error)
            },
        )

    private suspend fun seedOnlinePeers(ownerId: String) {
        if (activeOwnerId != ownerId || _ownVisibility.value == PresenceVisibility.NOBODY) return
        suspendRunCatching { remote.getMyOnlinePeers() }
            .onSuccess { rows ->
                if (activeOwnerId != ownerId) return@onSuccess
                recordServerTime(rows.firstOrNull()?.serverNow)
                val offset = serverClockOffset.value
                val seededIds = HashSet<UserId>(rows.size)
                val seededEntries = rows.associate { dto ->
                    val id = UserId(dto.userId)
                    seededIds.add(id)
                    id to dto.toCachedPeer(offset)
                }
                peerCache.update { current ->
                    val next = HashMap(current)
                    // Any previously online peer omitted from the fresh online set is no longer
                    // online or no longer permitted (e.g. after switching visibility or unfriend).
                    for ((id, entry) in current) {
                        if (entry.presence.isOnline && id !in seededIds) {
                            next[id] = entry.copy(
                                presence = entry.presence.copy(isOnline = false),
                                leaseExpiresAt = null,
                            )
                        }
                    }
                    next.putAll(seededEntries)
                    next
                }
            }
            .onFailure { cause ->
                log.w(cause) { "Seeding online peers failed" }
            }
    }

    private suspend fun refreshAllWatchedPeers() {
        val watched = watchedLock.withLock { watchedCounts.keys.toList() }
        val known = peerCache.value.keys
        val targets = (watched + known).distinct()
        if (targets.isNotEmpty()) {
            refreshPeers(targets)
        }
    }

    private suspend fun refreshPeers(targets: List<UserId>) {
        val ownerId = activeOwnerId ?: return
        if (_ownVisibility.value == PresenceVisibility.NOBODY) {
            peerCache.update { current ->
                current + targets.associateWith(CachedPeerPresence::hidden)
            }
            return
        }
        val wireIds = targets.map(UserId::value).distinct()
        if (wireIds.isEmpty()) return

        suspendRunCatching { remote.getPeerPresence(wireIds) }
            .onSuccess { rows ->
                if (activeOwnerId != ownerId) return@onSuccess
                recordServerTime(rows.firstOrNull()?.serverNow)
                val offset = serverClockOffset.value
                val byId = rows.associate { dto -> UserId(dto.userId) to dto.toCachedPeer(offset) }
                peerCache.update { current ->
                    val next = HashMap(current)
                    for (id in targets) {
                        next[id] = byId[id] ?: CachedPeerPresence.hidden(id)
                    }
                    next
                }
            }
            .onFailure { cause ->
                log.w(cause) { "Refreshing peer presence failed" }
            }
    }

    private fun globalChannelFlow(config: GlobalPresenceConfig): Flow<Set<UserId>> {
        var previousChannelIds: Set<UserId> = emptySet()
        return remote.onlineUserIds(userId = config.userId, trackSelf = config.trackSelf)
            .map<Set<String>, Set<UserId>> { ids ->
                val mapped = ids.mapTo(HashSet(ids.size), ::UserId)
                val cache = peerCache.value
                val joinedOrStale = mapped.filter { id ->
                    id.value != config.userId && cache[id]?.presence?.isOnline != true
                }
                val departed = previousChannelIds.filter { id ->
                    id.value != config.userId && id !in mapped && cache[id]?.presence?.isOnline == true
                }
                previousChannelIds = mapped
                val toVerify = (joinedOrStale + departed).distinct()
                if (toVerify.isNotEmpty()) {
                    applicationScope.launch { refreshPeers(toVerify) }
                }
                mapped
            }
            .retryWhen { cause, attempt ->
                log.w(cause) { "Presence connection failed (attempt ${attempt + 1}), retrying" }
                emit(NoOneOnline)
                delay(min(MAX_RETRY_DELAY_SECONDS, 1L shl attempt.toInt().coerceAtMost(MAX_SHIFT)).seconds)
                true
            }
            .onStart { emit(NoOneOnline) }
    }

    private fun recordServerTime(serverNow: Instant?) {
        if (serverNow != null) {
            serverClockOffset.value = clock.now() - serverNow
        }
    }

    private suspend fun registerWatcher(userId: UserId): Boolean = watchedLock.withLock {
        val next = (watchedCounts[userId] ?: 0) + 1
        watchedCounts[userId] = next
        next == 1
    }

    private suspend fun unregisterWatcher(userId: UserId) {
        watchedLock.withLock {
            val next = (watchedCounts[userId] ?: 0) - 1
            if (next <= 0) watchedCounts.remove(userId) else watchedCounts[userId] = next
        }
    }

    private data class GlobalPresenceConfig(
        val userId: String,
        val trackSelf: Boolean,
    )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MAX_RETRY_DELAY_SECONDS = 30L
        const val MAX_SHIFT = 5
        val DEFAULT_HEARTBEAT_INTERVAL: Duration = 30.seconds
        val LEASE_EXPIRY_GRACE: Duration = 250.milliseconds
        val NoOneOnline: Set<UserId> = emptySet()

        fun visibilityStorageKey(userId: String): String = "presence_visibility:$userId"
    }
}

private data class CachedPeerPresence(
    val presence: UserPresence,
    val leaseExpiresAt: Instant?,
) {
    companion object {
        fun hidden(userId: UserId): CachedPeerPresence = CachedPeerPresence(
            presence = UserPresence.hidden(userId),
            leaseExpiresAt = null,
        )
    }
}

private fun PeerPresenceDto.toCachedPeer(clockOffset: Duration): CachedPeerPresence = CachedPeerPresence(
    presence = UserPresence(
        userId = UserId(userId),
        isOnline = isOnline,
        lastSeenAt = lastSeenAt?.plus(clockOffset),
    ),
    leaseExpiresAt = if (isOnline) leaseExpiresAt?.plus(clockOffset) else null,
)
