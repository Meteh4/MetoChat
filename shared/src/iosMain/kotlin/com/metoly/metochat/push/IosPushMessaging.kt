@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iOS push through Apple Push Notification service, targeted by the device token (ADR 0013).
 *
 * The Swift [IosPushBridge] reports the permission and the token; this class turns those callbacks
 * into flows and asks for a token when somebody signs in or the app comes forward. The permission
 * is *asked* by the UI (`AppPermission.Notifications`), because only a screen may open a system
 * prompt.
 */
internal class IosPushMessaging(
    private val bridge: IosPushBridge,
) : PushMessaging {

    private val log = Logger.withTag("IosPushMessaging")

    private val permission = MutableStateFlow(bridge.currentPermission().toPermission())
    private val target = MutableStateFlow(bridge.currentDeviceToken())

    init {
        bridge.setListener(
            object : IosPushListener {
                override fun onPermissionChanged(permission: IosNotificationPermission) {
                    this@IosPushMessaging.permission.value = permission.toPermission()
                }

                override fun onDeviceTokenChanged(token: String?) {
                    this@IosPushMessaging.target.value = token
                }
            },
        )
    }

    override val isSupported: Boolean get() = true

    override val platform: PushPlatform get() = PushPlatform.Ios

    override fun observePermission(): Flow<PushPermission> = permission.asStateFlow()

    override fun observeTarget(): Flow<String?> = target.asStateFlow()

    override suspend fun requestRegistration() {
        // The permission may have been changed in the Settings app while the app was away.
        permission.value = bridge.currentPermission().toPermission()
        target.value = bridge.currentDeviceToken()
        runCatching { bridge.registerForRemoteNotifications() }
            .onFailure { error -> log.w(error) { "Asking iOS for a device token failed" } }
    }
}

private fun IosNotificationPermission.toPermission(): PushPermission = when (this) {
    IosNotificationPermission.NotDetermined -> PushPermission.NotDetermined
    IosNotificationPermission.Granted -> PushPermission.Granted
    IosNotificationPermission.Denied -> PushPermission.Denied
}
