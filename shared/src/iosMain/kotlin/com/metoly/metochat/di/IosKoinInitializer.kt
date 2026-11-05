@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.di

import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
import com.metoly.metochat.core.data.location.DeviceLocationProvider
import com.metoly.metochat.core.data.media.excludeAppDataFromBackup
import com.metoly.metochat.core.data.notification.IosNotificationSnapshotBridge as DataNotificationSnapshotBridge
import com.metoly.metochat.push.IosNotificationSnapshotBridge
import com.metoly.metochat.core.data.widget.IosWidgetSnapshotProtector
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.widget.WidgetReloader
import com.metoly.metochat.location.IosDeviceLocationProvider
import com.metoly.metochat.location.IosLocationBridge
import com.metoly.metochat.nativesignin.IosNativeIdTokenSource
import com.metoly.metochat.nativesignin.IosNativeSignInBridge
import com.metoly.metochat.push.IosNotificationPanel
import com.metoly.metochat.push.IosPushBridge
import com.metoly.metochat.push.IosPushMessaging
import com.metoly.metochat.qr.IosQrCodeScanner
import com.metoly.metochat.qr.IosQrCodeScannerBridge
import com.metoly.metochat.widget.IosWidgetBridge
import com.metoly.metochat.widget.IosWidgetReloader
import org.koin.dsl.module

/**
 * iOS entry point for dependency injection. Called once from `iOSApp.init` (Swift:
 * `IosKoinInitializerKt.doInitKoin(nativeSignIn: ..., location: ..., push: ...,
 * qrScanner: ..., widget: WidgetBridge())`), before any UI exists.
 */
fun initKoin(
    nativeSignIn: IosNativeSignInBridge,
    location: IosLocationBridge,
    push: IosPushBridge,
    qrScanner: IosQrCodeScannerBridge,
    widget: IosWidgetBridge,
    notificationSnapshot: IosNotificationSnapshotBridge,
) {
    // Before the database is opened: what the device backup may copy is decided per path, and the
    // key that opens every E2EE message lives in one of them (ADR 0048 §2.5).
    excludeAppDataFromBackup()
    initKoin {
        modules(
            module {
                single<NativeIdTokenSource> { IosNativeIdTokenSource(nativeSignIn) }
                single<DeviceLocationProvider> { IosDeviceLocationProvider(location) }
                single<PushMessaging> { IosPushMessaging(push) }
                single<DataNotificationSnapshotBridge> {
                    object : DataNotificationSnapshotBridge {
                        override fun publishSnapshot(json: String): Boolean = notificationSnapshot.publishSnapshot(json)
                        override fun forgetSnapshot(): Boolean = notificationSnapshot.forgetSnapshot()
                    }
                }
                // QR invites: AVFoundation scanner sheet implemented in Swift (ADR 0047).
                single<QrCodeScanner> { IosQrCodeScanner(qrScanner) }
                // WidgetKit timeline reloads are requested after every snapshot write (ADR 0049 §2).
                single<WidgetReloader> { IosWidgetReloader(widget) }
                single<IosWidgetSnapshotProtector> {
                    object : IosWidgetSnapshotProtector {
                        override fun protect(json: String): String? = widget.protectSnapshot(json)
                        override fun forget(): Boolean = widget.forgetSnapshotKey()
                    }
                }
            },
        )
    }
    // The Notification Center follows the app from here on: an opened chat drops its alerts (ADR 0023).
    IosNotificationPanel.start()
}
