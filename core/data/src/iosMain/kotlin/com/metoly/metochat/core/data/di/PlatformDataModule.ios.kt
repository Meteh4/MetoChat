@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.data.connectivity.IosNetworkMonitor
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.IosMlsDeviceOnboarding
import com.metoly.metochat.core.data.e2ee.IosMlsSessionBridge
import com.metoly.metochat.core.data.e2ee.IosMlsHistoryArchiveKeyStore
import com.metoly.metochat.core.data.e2ee.MlsHistoryArchiveKeyStore
import com.metoly.metochat.core.data.e2ee.MlsDeviceEnrollment
import com.metoly.metochat.core.data.e2ee.MlsDeviceOnboarding
import com.metoly.metochat.core.data.e2ee.MlsNativeSessionStore
import com.metoly.metochat.core.data.e2ee.NativeMlsSessionAdapter
import com.metoly.metochat.core.data.local.NativeSessionEraser
import com.metoly.metochat.core.data.media.AudioInspector
import com.metoly.metochat.core.data.media.IosAudioInspector
import com.metoly.metochat.core.data.media.IosVideoInspector
import com.metoly.metochat.core.data.media.IosVideoToolkit
import com.metoly.metochat.core.data.media.IosVideoTranscoder
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.media.recording.IosVoiceRecorder
import com.metoly.metochat.core.data.notification.UnsupportedDesktopNotificationService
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

// Native sign-in, device location, push and QR scanning wrap Swift code (AuthenticationServices,
// GoogleSignIn, Core Location, AVFoundation) and are therefore bound by the `:shared` framework
// entry point (`initKoin(nativeSignIn:location:push:qrScanner:)`), not here.
internal actual val platformDataModule: Module = module {
    single<CoroutineDispatcher>(named(IO_DISPATCHER)) { Dispatchers.IO }
    single<DevicePreferencesDataSource> { IosDevicePreferencesDataSource() }
    single<NetworkMonitor> { IosNetworkMonitor(scope = get(named(APPLICATION_SCOPE))) }
    single<VideoInspector> { IosVideoInspector() }
    single<VideoToolkit> { IosVideoToolkit(ioDispatcher = get(named(IO_DISPATCHER))) }
    single<VideoTranscoder> { IosVideoTranscoder(ioDispatcher = get(named(IO_DISPATCHER))) }
    single<AudioInspector> { IosAudioInspector() }
    single<VoiceRecorder> { IosVoiceRecorder(files = get(), scope = get(named(APPLICATION_SCOPE))) }
    single<StickerBackgroundRemover> { IosStickerBackgroundRemover() }
    single { IosDeviceIdentity(preferences = get()) }
    single<DeviceIdentity> { get<IosDeviceIdentity>() }
    // Keychain, no-backup device identity and the SQLCipher handle share the same owner lifecycle
    // as Android: sign-out/account-switch erasure finishes before publishing another Room owner.
    single {
        val identity = get<IosDeviceIdentity>()
        IosMlsSessionBridge({ identity.deviceInfo().deviceId },
            rotateInstallation = identity::rotateInstallationId)
    }
    single<NativeSessionEraser> { get<IosMlsSessionBridge>() }
    single<MlsNativeSessionStore> { NativeMlsSessionAdapter(bridge = get<IosMlsSessionBridge>(), owner = get()) }
    single<MlsHistoryArchiveKeyStore> { IosMlsHistoryArchiveKeyStore() }
    single { MlsDeviceEnrollment(native = get<MlsNativeSessionStore>(), remote = get(), owner = get()) }
    single<MlsDeviceOnboarding> {
        IosMlsDeviceOnboarding(bridge = get(), enrollment = get(), owner = get())
    }
    // Push is the OS channel here; the desktop notification area is never used (ADR 0042).
    single<DesktopNotificationService> { UnsupportedDesktopNotificationService }
    // Home-screen widgets (ADR 0049): the snapshot is written into the App Group container that
    // the WidgetKit extension reads. The WidgetReloader is bound in IosKoinInitializer because its
    // Swift bridge lives in the app target, not in this module.
    single<WidgetSnapshotSink> { IosWidgetSnapshotSink() }
}
