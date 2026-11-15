@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.data.connectivity.IosNetworkMonitor
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.media.AudioInspector
import com.metoly.metochat.core.data.media.IosAudioInspector
import com.metoly.metochat.core.data.media.IosVideoInspector
import com.metoly.metochat.core.data.media.IosVideoToolkit
import com.metoly.metochat.core.data.media.IosVideoTranscoder
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.media.recording.IosVoiceRecorder
import com.metoly.metochat.core.data.notification.IosNotificationSnapshotPublisher
import com.metoly.metochat.core.data.notification.UnsupportedDesktopNotificationService
import com.metoly.metochat.core.data.notification.VaultNotificationSecrets
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.data.settings.IosDevicePreferencesDataSource
import com.metoly.metochat.core.data.sticker.IosStickerBackgroundRemover
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.data.user.IosDeviceIdentity
import com.metoly.metochat.core.data.widget.IosWidgetSnapshotSink
import com.metoly.metochat.core.data.widget.WidgetSnapshotSink
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.media.video.VideoToolkit
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import com.metoly.metochat.core.data.e2ee.IosWrappingKeyProvider
import com.metoly.metochat.core.data.e2ee.MlsNativeOutgoingAdapter
import com.metoly.metochat.core.data.e2ee.MlsNativeReceiveAdapter
import com.metoly.metochat.core.data.e2ee.MlsProviderStateReaderFactory
import com.metoly.metochat.core.data.e2ee.UnavailableMlsNativeOutgoingAdapter
import com.metoly.metochat.core.data.e2ee.UnavailableMlsNativeReceiveAdapter
import com.metoly.metochat.core.data.e2ee.UnavailableMlsProviderStateReaderFactory
import com.metoly.metochat.core.data.e2ee.WrappingKeyProvider

// Native sign-in, device location, push and QR scanning wrap Swift code (AuthenticationServices,
// GoogleSignIn, Core Location, AVFoundation) and are therefore bound by the `:shared` framework
// entry point (`initKoin(nativeSignIn:location:push:qrScanner:)`), not here.
internal actual val platformDataModule: Module = module {
    // The vault's root is a device-only Keychain item (P01-004): after first unlock, never in a backup, and not in any extension's access group.
    // The wrapping provider uses only stateless random/AES operations. Do not inject the app's CryptoPlatform:
    // its VaultCryptoKeyStore depends on ProtectedSecretVault, which depends on this provider.
    single<WrappingKeyProvider> { IosWrappingKeyProvider() }
    // The Kotlin/Android foreign-trait bridge is not present on this target yet. Keep the native
    // recovery gate explicitly unavailable rather than creating an empty provider reader.
    single<MlsProviderStateReaderFactory> { UnavailableMlsProviderStateReaderFactory }
    single<MlsNativeReceiveAdapter> { UnavailableMlsNativeReceiveAdapter }
    single<MlsNativeOutgoingAdapter> { UnavailableMlsNativeOutgoingAdapter }
    single<CoroutineDispatcher>(named(IO_DISPATCHER)) { Dispatchers.IO }
    single<DevicePreferencesDataSource> { IosDevicePreferencesDataSource() }
    single<NetworkMonitor> { IosNetworkMonitor(scope = get(named(APPLICATION_SCOPE))) }
    single<VideoInspector> { IosVideoInspector() }
    single<VideoToolkit> { IosVideoToolkit(ioDispatcher = get(named(IO_DISPATCHER))) }
    single<VideoTranscoder> { IosVideoTranscoder(ioDispatcher = get(named(IO_DISPATCHER))) }
    single<AudioInspector> { IosAudioInspector() }
    single<VoiceRecorder> { IosVoiceRecorder(files = get(), scope = get(named(APPLICATION_SCOPE))) }
    single<StickerBackgroundRemover> { IosStickerBackgroundRemover() }
    single<DeviceIdentity> { IosDeviceIdentity(preferences = get()) }
    // Push is the OS channel here; the desktop notification area is never used (ADR 0042).
    single<DesktopNotificationService> { UnsupportedDesktopNotificationService }
    single { VaultNotificationSecrets(metadata = get(), keyStore = get()) }
    single(createdAtStart = true) {
        IosNotificationSnapshotPublisher(
            bridge = get(), owner = get(), metadata = get(), sealedSecrets = get(), preferences = get(), auth = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
    // Home-screen widgets (ADR 0049): the snapshot is written into the App Group container that
    // the WidgetKit extension reads. The WidgetReloader is bound in IosKoinInitializer because its
    // Swift bridge lives in the app target, not in this module.
    single<WidgetSnapshotSink> { IosWidgetSnapshotSink(protector = get()) }
}
