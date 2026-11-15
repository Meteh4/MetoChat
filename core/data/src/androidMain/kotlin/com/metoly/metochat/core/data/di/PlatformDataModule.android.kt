@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.data.auth.nativesignin.AndroidNativeIdTokenSource
import com.metoly.metochat.core.data.auth.nativesignin.ForegroundActivityTracker
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
import com.metoly.metochat.core.data.connectivity.AndroidNetworkMonitor
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.location.AndroidDeviceLocationProvider
import com.metoly.metochat.core.data.location.DeviceLocationProvider
import com.metoly.metochat.core.data.media.AndroidAudioInspector
import com.metoly.metochat.core.data.media.AndroidVideoInspector
import com.metoly.metochat.core.data.media.AndroidVideoToolkit
import com.metoly.metochat.core.data.media.AndroidVideoTranscoder
import com.metoly.metochat.core.data.media.AudioInspector
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.media.recording.AndroidVoiceRecorder
import com.metoly.metochat.core.data.notification.AndroidPushMessaging
import com.metoly.metochat.core.data.notification.UnsupportedDesktopNotificationService
import com.metoly.metochat.core.data.qrcode.AndroidQrCodeScanner
import com.metoly.metochat.core.data.settings.AndroidDevicePreferencesDataSource
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.data.sticker.AndroidStickerBackgroundRemover
import com.metoly.metochat.core.data.user.AndroidDeviceIdentity
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.data.widget.AndroidWidgetReloader
import com.metoly.metochat.core.data.widget.AndroidWidgetSnapshotSink
import com.metoly.metochat.core.data.widget.WidgetSnapshotSink
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.media.video.VideoToolkit
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.domain.widget.WidgetReloader
import com.metoly.metochat.core.network.OAuthClientIds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import com.metoly.metochat.core.data.e2ee.AndroidMlsNativeOutgoingAdapter
import com.metoly.metochat.core.data.e2ee.AndroidMlsNativeReceiveAdapter
import com.metoly.metochat.core.data.e2ee.AndroidMlsProviderStateReaderFactory
import com.metoly.metochat.core.data.e2ee.MlsNativeOutgoingAdapter
import com.metoly.metochat.core.data.e2ee.MlsNativeReceiveAdapter
import com.metoly.metochat.core.data.e2ee.MlsProviderStateReaderFactory
import com.metoly.metochat.core.data.e2ee.AndroidWrappingKeyProvider
import com.metoly.metochat.core.data.e2ee.WrappingKeyProvider

internal actual val platformDataModule: Module = module {
    // The vault's wrapping key (P01-003): AES-256-GCM in the Android Keystore, StrongBox where the device has it.
    single<WrappingKeyProvider> { AndroidWrappingKeyProvider() }
    // The native reader is owner-bound to this protected Room facade. If the Rust library or its
    // generated binding is unavailable, the factory returns null and startup remains fenced.
    // Register both the concrete type and its common interface: AndroidMlsNativeReceiveAdapter
    // needs the concrete factory for its storage-backend entry point, while the startup supervisor
    // consumes the platform-independent reader-factory interface.
    single {
        val owner = get<com.metoly.metochat.core.data.local.LocalDataOwner>()
        AndroidMlsProviderStateReaderFactory(
            primitives = get(),
            ownerId = { owner.userId.value },
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    single<MlsProviderStateReaderFactory> { get<AndroidMlsProviderStateReaderFactory>() }
    // The native receive adapter is wired into the shared receive path, but it still returns only
    // provider/journal refusals until the generated binding and deployed OpenMLS message caller are
    // validated on Android. It never supplies an empty-provider fallback.
    single<MlsNativeReceiveAdapter> {
        AndroidMlsNativeReceiveAdapter(
            factory = get(),
            owner = get(),
            identity = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    single<MlsNativeOutgoingAdapter> {
        AndroidMlsNativeOutgoingAdapter(
            factory = get(),
            owner = get(),
            identity = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    // Eager: it must observe activities from the very first one to know the current UI host.
    single(createdAtStart = true) { ForegroundActivityTracker(androidApplication()) }

    single<NativeIdTokenSource> {
        AndroidNativeIdTokenSource(
            appContext = androidContext(),
            activityTracker = get(),
            googleWebClientId = get<OAuthClientIds>().googleWebClientId,
        )
    }

    single<CoroutineDispatcher>(named(IO_DISPATCHER)) { Dispatchers.IO }
    // Eager so SharedPreferences starts loading on a background thread during Application.onCreate
    // instead of blocking MainActivity's first frame on awaitLoadedLocked() (ADR 0035, R-PERF-1).
    single<DevicePreferencesDataSource>(createdAtStart = true) { AndroidDevicePreferencesDataSource(androidContext()) }
    single<NetworkMonitor> { AndroidNetworkMonitor(context = androidContext(), scope = get(named(APPLICATION_SCOPE))) }
    single<VideoInspector> { AndroidVideoInspector(androidContext()) }
    single<VideoToolkit> { AndroidVideoToolkit(context = androidContext(), ioDispatcher = get(named(IO_DISPATCHER))) }
    single<VideoTranscoder> { AndroidVideoTranscoder(androidContext()) }
    single<AudioInspector> { AndroidAudioInspector(androidContext()) }
    single<VoiceRecorder> {
        AndroidVoiceRecorder(context = androidContext(), files = get(), scope = get(named(APPLICATION_SCOPE)))
    }
    single<DeviceLocationProvider> { AndroidDeviceLocationProvider(androidContext()) }
    single<StickerBackgroundRemover> { AndroidStickerBackgroundRemover() }
    single<PushMessaging> { AndroidPushMessaging(context = androidContext(), firebase = get()) }
    // Push is the OS channel here; the desktop notification area is never used (ADR 0042).
    single<DesktopNotificationService> { UnsupportedDesktopNotificationService }
    single<DeviceIdentity> { AndroidDeviceIdentity(context = androidContext(), preferences = get()) }
    // QR invites: Play services shows the scanner UI, so no CAMERA permission is declared.
    single<QrCodeScanner> { AndroidQrCodeScanner(androidContext()) }
    // Home-screen widgets (ADR 0049): the snapshot is written to filesDir, shared with the Glance
    // receivers that render it.
    single<WidgetSnapshotSink> { AndroidWidgetSnapshotSink(androidContext()) }
    // Redraws both Glance widgets after the publisher wrote the shared files.
    single<WidgetReloader> { AndroidWidgetReloader(androidContext()) }
}
