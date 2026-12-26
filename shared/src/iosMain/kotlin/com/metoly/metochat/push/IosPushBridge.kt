@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName

/**
 * The notification permission as iOS reports it.
 *
 * Declared here instead of reusing `PushPermission` from `core:model`: a Kotlin/Native framework
 * exports the declarations of its own module, not those of an `implementation` dependency, so the
 * Swift bridge may only see types of this module. [IosPushMessaging] maps the value.
 */
@OptIn(ExperimentalObjCName::class)
enum class IosNotificationPermission {

    /** iOS shows its prompt the first time the app asks. */
    @ObjCName("notDetermined")
    NotDetermined,

    @ObjCName("granted")
    Granted,

    /** Denied (in the prompt or in Settings); only the Settings app can change it. */
    @ObjCName("denied")
    Denied,
}

/**
 * Apple Push Notification service implemented in Swift (`iosApp/iosApp/Push/PushBridge.swift`),
 * because the permission state, the device token and the notification delegate are reported through
 * `UNUserNotificationCenterDelegate` and `UIApplicationDelegate` callbacks, which Kotlin cannot
 * subclass.
 *
 * Contract for implementations:
 * - [currentPermission] and [currentDeviceToken] are **synchronous** and answer from state the Swift
 *   side has already cached (iOS reports the permission and the token asynchronously); they must
 *   never block.
 * - [setListener] MUST keep the listener and report every later change through it, on the main
 *   thread.
 * - [registerForRemoteNotifications] asks iOS for a device token; the permission is asked by the UI
 *   (`AppPermission.Notifications`), not here.
 */
interface IosPushBridge {

    /** The notification permission iOS currently reports. */
    fun currentPermission(): IosNotificationPermission

    /** The APNs device token as hex, or `null` before iOS delivered one. */
    fun currentDeviceToken(): String?

    /** Asks iOS for a device token; every change arrives through the listener. */
    fun registerForRemoteNotifications()

    /** Registers the listener of permission and device-token changes. */
    fun setListener(listener: IosPushListener)
}

/** What the Kotlin side wants to know about the platform. Called on the main thread. */
interface IosPushListener {

    fun onPermissionChanged(permission: IosNotificationPermission)

    /** A new device token, or `null` when iOS retired the old one. */
    fun onDeviceTokenChanged(token: String?)
}
