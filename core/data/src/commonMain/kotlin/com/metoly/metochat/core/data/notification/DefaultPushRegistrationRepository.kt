@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.onSuccess
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.network.notification.NotificationRemoteDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps this installation's row in `device_tokens` in line with reality.
 *
 * The server decides *what* it sends (participants, mutes, preferences, message age). This class
 * only keeps the *where* up to date.
 *
 * - When signed in on a platform with push support and permission granted, it registers the target.
 *   It registers again whenever the platform hands over a new one (a reinstallation gets a new
 *   Firebase Installation ID, and iOS may rotate the device token).
 * - When permission is revoked or on a platform without push (desktop), it removes the target so
 *   nothing is sent anywhere.
 *
 * `sync()` runs at startup, when the app comes forward, when the connection returns, and whenever
 * one of the inputs changes. Registering twice is harmless because the RPC only bumps `updated_at`,
 * which also keeps the row fresh for the server's stale-device rule.
 */
internal class DefaultPushRegistrationRepository(
    private val messaging: PushMessaging,
    private val remote: NotificationRemoteDataSource,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val liveUpdates: LiveUpdatesRepository,
    applicationScope: CoroutineScope,
) : PushRegistrationRepository {

    private val log = Logger.withTag("PushRegistration")

    init {
        applicationScope.launch {
            combine(
                owner.userId,
                messaging.observeTarget(),
                messaging.observePermission(),
                combine(network.isOnline, liveUpdates.isAppInForeground) { isOnline, isInForeground -> isOnline to isInForeground },
            ) { userId, target, permission, (isOnline, isInForeground) ->
                Sync(userId = userId, target = target, permission = permission, canReach = isOnline && isInForeground)
            }
                .distinctUntilChanged()
                .collectLatest { state ->
                    if (state.isWorthSyncing) {
                        sync()
                    } else {
                        log.d { "No push registration sync: signed out, or the app is not on screen." }
                    }
                }
        }
    }

    override suspend fun sync(): EmptyResult<NotificationError> {
        if (owner.userId.value == null) return AppResult.Success(Unit)
        if (!network.isOnline.value) return AppResult.Success(Unit)

        // Re-reads the permission the user may have changed in the system settings meanwhile, and
        // makes the platform hand over a target if this installation does not have one yet.
        messaging.requestRegistration()
        val target = messaging.observeTarget().first()
        val permission = messaging.observePermission().first()

        val platform = messaging.platform.value
        val shouldReceive = messaging.isSupported && permission.isGranted
        return when {
            shouldReceive && target != null -> call { remote.registerDevice(platform, target) }
                .onSuccess { log.i { "Registered this installation for $platform push." } }
            // Nothing is allowed to arrive here: the row must go, or the server keeps pushing to a
            // device whose user revoked the permission.
            target != null -> call { remote.unregisterDevice(target) }
                .onSuccess {
                    log.w {
                        "Removed this installation's push registration: notifications are not allowed " +
                            "($permission), so a push would never be shown."
                    }
                }
            // The platform has not delivered a target yet: wait, it will announce one. The
            // permission is in the line because it decides what happens once the target arrives —
            // without it, "no target" reads like the only thing standing in the way.
            else -> AppResult.Success(Unit).also {
                log.d { "No push target yet; waiting for the platform to deliver one (notifications: $permission)." }
            }
        }
    }

    override suspend fun removeCurrentTarget(): EmptyResult<NotificationError> {
        val target = suspendRunCatching { messaging.observeTarget().first() }.getOrNull() ?: return AppResult.Success(Unit)
        return call { remote.unregisterDevice(target) }
    }

    private suspend fun call(block: suspend () -> Unit): EmptyResult<NotificationError> =
        suspendRunCatching { block() }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Updating the push registration failed" }
                AppResult.Failure(error.toNotificationError())
            },
        )

    /** The inputs that can make the stored registration wrong. */
    private data class Sync(
        val userId: String?,
        val target: String?,
        val permission: PushPermission,
        val canReach: Boolean,
    ) {
        /** Nothing to do while signed out (the sign-out removes the row) or while unreachable. */
        val isWorthSyncing: Boolean get() = userId != null && canReach
    }
}
