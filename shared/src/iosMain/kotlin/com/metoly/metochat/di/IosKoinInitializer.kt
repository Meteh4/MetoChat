@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.di

import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
import com.metoly.metochat.core.data.location.DeviceLocationProvider
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.location.IosDeviceLocationProvider
import com.metoly.metochat.location.IosLocationBridge
import com.metoly.metochat.nativesignin.IosNativeIdTokenSource
import com.metoly.metochat.nativesignin.IosNativeSignInBridge
import com.metoly.metochat.push.IosNotificationPanel
import com.metoly.metochat.push.IosPushBridge
import com.metoly.metochat.push.IosPushMessaging
import org.koin.dsl.module

/**
 * iOS entry point for dependency injection. Called once from `iOSApp.init` (Swift:
 * `IosKoinInitializerKt.doInitKoin(nativeSignIn: NativeSignInBridge(), location: LocationBridge(),
 * push: PushBridge())`), before any UI exists.
 */
fun initKoin(
    nativeSignIn: IosNativeSignInBridge,
    location: IosLocationBridge,
    push: IosPushBridge,
) {
    initKoin {
        modules(
            module {
                single<NativeIdTokenSource> { IosNativeIdTokenSource(nativeSignIn) }
                single<DeviceLocationProvider> { IosDeviceLocationProvider(location) }
                single<PushMessaging> { IosPushMessaging(push) }
            },
        )
    }
    // The Notification Center follows the app from here on: an opened chat drops its alerts (ADR 0023).
    IosNotificationPanel.start()
}
