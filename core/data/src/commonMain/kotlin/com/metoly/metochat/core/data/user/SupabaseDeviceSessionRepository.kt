@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.keepListening
import com.metoly.metochat.core.data.e2ee.MlsDeviceOnboarding
import com.metoly.metochat.core.data.e2ee.MlsEnrollmentOutcome
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.model.user.DeviceSession
import com.metoly.metochat.core.model.user.DeviceSessionError
import com.metoly.metochat.core.network.user.DeviceSessionRemoteDataSource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The account's signed-in devices (ADR 0038).
 *
 * This installation registers itself and keeps a heartbeat (at start, on returning to the
 * foreground, and after a Realtime signal), so the list on every other device becomes the truth of
 * who is signed in. The list itself is never cached: [sessions] is only what the server last said.
 *
 * A failed refresh with [DeviceSessionError.SessionEnded] means this device was signed out
 * elsewhere; the repository ends the local session at once, because the access token it holds is
 * already meaningless to the server.
 */
internal class SupabaseDeviceSessionRepository(
    private val remote: DeviceSessionRemoteDataSource,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val liveUpdates: LiveUpdatesRepository,
    private val sessionRepository: SessionRepository,
    private val clock: Clock,
    private val applicationScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val touchInterval: Duration = DEFAULT_TOUCH_INTERVAL,
    /**
     * How often a device that stays in the foreground keeps reporting in.
     *
     * A session is only "seen" when something asks the server; an app left open all day would
     * otherwise show the timestamp of its morning start on every other device. `null` disables the
     * ticker (tests, and any platform that would rather save the battery).
     */
    private val heartbeatInterval: Duration? = DEFAULT_HEARTBEAT_INTERVAL,
    private val mlsOnboarding: MlsDeviceOnboarding? = null,
    /**
     * Classifies a failed call. A seam, not a design: Supabase's exceptions cannot be built
     * without an `HttpResponse`, so the only way to test "the server says this session ended"
     * is to inject that answer.
     */
    private val mapError: (Throwable) -> DeviceSessionError = { it.toDeviceSessionError() },
) : DeviceSessionRepository {

    private val log = Logger.withTag("DeviceSessionRepository")
    private val _sessions = MutableStateFlow<List<DeviceSession>?>(null)
    private val touchLock = Mutex()
    private var lastTouchAt: Instant? = null

    override val sessions: StateFlow<List<DeviceSession>?> = _sessions.asStateFlow()

    init {
        applicationScope.launch {
            owner.userId.collectLatest { userId ->
                _sessions.value = null
                lastTouchAt = null
                if (userId == null) return@collectLatest

                coroutineScope {
                    launch { registerCurrentDevice(userId) }
                    launch {
                        remote.observeDeviceSessionSignals(userId)
                            .keepListening(log, "signed-in devices")
                            .collect { refreshForOwner(userId, quiet = true) }
                    }
                    launch {
                        // `isAppInForeground` is a StateFlow: it already emits only on change, and
                        // applying `distinctUntilChanged` to it is deprecated precisely because it
                        // cannot have an effect.
                        liveUpdates.isAppInForeground
                            .collectLatest { inForeground -> followForeground(inForeground) }
                    }
                }
            }
        }
    }

    override suspend fun refresh(): EmptyResult<DeviceSessionError> {
        val userId = owner.userId.value ?: return AppResult.Failure(DeviceSessionError.SessionExpired)
        return refreshForOwner(userId, quiet = false)
    }

    override suspend fun revoke(deviceSessionId: String): EmptyResult<DeviceSessionError> {
        val userId = owner.userId.value ?: return AppResult.Failure(DeviceSessionError.SessionExpired)
        return suspendRunCatching { remote.revokeDeviceSession(deviceSessionId) }.fold(
            onSuccess = {
                removeLocally(deviceSessionId)
                // If the revoked session was this device's own, the server just deleted it: the
                // list that follows answers MC028 and ends this session through the branch below,
                // instead of leaving the app holding a token the server no longer honours.
                refreshForOwner(userId, quiet = true)
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                when (val mapped = mapError(error)) {
                    // Another device (or this one, twice) already ended it: the wanted end state.
                    DeviceSessionError.NotFound -> {
                        removeLocally(deviceSessionId)
                        AppResult.Success(Unit)
                    }
                    DeviceSessionError.SessionEnded -> {
                        endLocalSession()
                        AppResult.Failure(mapped)
                    }
                    else -> {
                        log.w(error) { "Signing device session $deviceSessionId out failed" }
                        AppResult.Failure(mapped)
                    }
                }
            },
        )
    }

    override suspend fun revokeOthers(): AppResult<Int, DeviceSessionError> {
        val userId = owner.userId.value ?: return AppResult.Failure(DeviceSessionError.SessionExpired)
        return suspendRunCatching { remote.revokeOtherDeviceSessions() }.fold(
            onSuccess = { revokedCount ->
                _sessions.update { current -> current?.filter { it.isCurrent } }
                refreshForOwner(userId, quiet = true)
                AppResult.Success(revokedCount)
            },
            onFailure = { error ->
                val mapped = mapError(error)
                if (mapped == DeviceSessionError.SessionEnded) endLocalSession() else {
                    log.w(error) { "Signing the other device sessions out failed" }
                }
                AppResult.Failure(mapped)
            },
        )
    }

    private suspend fun registerCurrentDevice(userId: String) {
        val info = withContext(ioDispatcher) { identity.deviceInfo() }
        suspendRunCatching {
            remote.registerDeviceSession(
                deviceId = info.deviceId,
                deviceName = info.deviceName,
                platform = info.platform.wireName,
                osVersion = info.osVersion,
                appVersion = info.appVersion,
            )
        }.fold(
            onSuccess = {
                lastTouchAt = clock.now()
                val refreshed = refreshForOwner(userId, quiet = true)
                // Never initialize the native identity before the *authenticated* installation
                // registration and a successful current-session refresh. A missing/torn vault
                // stays unavailable, not an invitation to recreate the signer or use legacy RPCs.
                if (refreshed is AppResult.Success && owner.userId.value == userId &&
                    _sessions.value?.any(DeviceSession::isCurrent) == true
                ) {
                    val outcome = suspendRunCatching {
                        mlsOnboarding?.afterRegisteredDeviceSession(userId, info.deviceId, clock.now())
                    }.onFailure { log.w { "MLS device onboarding failed closed" } }.getOrNull()
                    if (mlsOnboarding != null && outcome !is MlsEnrollmentOutcome.Available &&
                        owner.userId.value == userId
                    ) log.w { "MLS device enrollment is not ready; encrypted send remains blocked" }
                }
            },
            onFailure = { error ->
                if (mapError(error) == DeviceSessionError.SessionEnded) {
                    endLocalSession()
                } else {
                    // Registration is best effort: the screen's refresh reports what matters.
                    log.w(error) { "Registering this device session failed" }
                }
            },
        )
    }

    /**
     * Reports in when the app returns to the foreground, then — while it stays there — every
     * [heartbeatInterval], so a phone left open does not look abandoned to the other devices.
     */
    private suspend fun followForeground(inForeground: Boolean) {
        if (!inForeground) return
        touchCurrentDevice()
        val interval = heartbeatInterval ?: return
        while (true) {
            delay(interval)
            touchCurrentDevice(force = true)
        }
    }

    private suspend fun touchCurrentDevice(force: Boolean = false) {
        touchLock.withLock {
            val now = clock.now()
            val last = lastTouchAt
            if (!force && last != null && now - last < touchInterval) return@withLock
            lastTouchAt = now
            suspendRunCatching { remote.touchDeviceSession() }
                .onFailure { error ->
                    val mapped = mapError(error)
                    if (mapped == DeviceSessionError.SessionEnded) endLocalSession() else {
                        log.d(error) { "Device session heartbeat failed" }
                    }
                }
        }
    }

    private suspend fun refreshForOwner(userId: String, quiet: Boolean): EmptyResult<DeviceSessionError> =
        suspendRunCatching { remote.listDeviceSessions().map { it.toDomain() } }.fold(
            onSuccess = { sessions ->
                if (owner.userId.value == userId) _sessions.value = sessions
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                val mapped = mapError(error)
                when {
                    mapped == DeviceSessionError.SessionEnded -> endLocalSession()
                    quiet -> log.d(error) { "Background refresh of device sessions failed" }
                    else -> log.w(error) { "Refreshing device sessions failed" }
                }
                AppResult.Failure(mapped)
            },
        )

    private fun removeLocally(deviceSessionId: String) {
        _sessions.update { current -> current?.filterNot { it.id == deviceSessionId } }
    }

    private suspend fun endLocalSession() {
        log.w { "This device's session ended elsewhere; clearing the local session" }
        _sessions.value = null
        sessionRepository.signOut()
    }

    private companion object {
        /** Heartbeats are cheap but not free: at most one per five minutes of foreground time. */
        val DEFAULT_TOUCH_INTERVAL: Duration = 5.minutes

        /**
         * A device left open keeps checking in every quarter of an hour. The server drops a
         * heartbeat less than 60 seconds after the previous one, so this is three times rarer
         * than it needs to be.
         */
        val DEFAULT_HEARTBEAT_INTERVAL: Duration = 15.minutes
    }
}
