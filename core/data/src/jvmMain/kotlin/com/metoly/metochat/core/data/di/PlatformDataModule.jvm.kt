@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
import com.metoly.metochat.core.data.auth.nativesignin.UnsupportedNativeIdTokenSource
import com.metoly.metochat.core.data.connectivity.JvmNetworkMonitor
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.location.DeviceLocationProvider
import com.metoly.metochat.core.data.location.UnsupportedDeviceLocationProvider
import com.metoly.metochat.core.data.media.AudioInspector
import com.metoly.metochat.core.data.media.JvmAudioInspector
import com.metoly.metochat.core.data.media.NoVideoInspector
import com.metoly.metochat.core.data.media.NoVideoTranscoder
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.media.recording.JvmVoiceRecorder
import com.metoly.metochat.core.data.notification.AwtDesktopNotificationService
import com.metoly.metochat.core.data.notification.UnsupportedPushMessaging
import com.metoly.metochat.core.data.qrcode.UnsupportedQrCodeScanner
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.data.settings.JvmDevicePreferencesDataSource
import com.metoly.metochat.core.data.sticker.JvmStickerBackgroundRemover
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.data.user.JvmDeviceIdentity
import com.metoly.metochat.core.data.widget.NoOpWidgetReloader
import com.metoly.metochat.core.data.widget.NoOpWidgetSnapshotSink
import com.metoly.metochat.core.data.widget.WidgetSnapshotSink
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.media.video.NoVideoToolkit
import com.metoly.metochat.core.domain.media.video.VideoToolkit
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.domain.widget.WidgetReloader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import com.metoly.metochat.core.data.e2ee.MlsNativeOutgoingAdapter
import com.metoly.metochat.core.data.e2ee.MlsNativeReceiveAdapter
import com.metoly.metochat.core.data.e2ee.MlsProviderStateReaderFactory
import com.metoly.metochat.core.data.e2ee.UnavailableMlsNativeOutgoingAdapter
import com.metoly.metochat.core.data.e2ee.UnavailableMlsNativeReceiveAdapter
import com.metoly.metochat.core.data.e2ee.UnavailableMlsProviderStateReaderFactory
import com.metoly.metochat.core.data.e2ee.UnprovisionedWrappingKeyProvider
import com.metoly.metochat.core.data.e2ee.WrappingKeyProvider

// Desktop has no native Google/Apple SDK: OAuth runs in the system browser with a loopback
// redirect + PKCE (RFC 8252). Embedded web views are deliberately not used (Google blocks them).
internal actual val platformDataModule: Module = module {
    // The desktop target has no vault to wrap with: the same honest `Unavailable` the iOS module reports.
    single<WrappingKeyProvider> { UnprovisionedWrappingKeyProvider }
    // Desktop has no generated native provider bridge; recovery remains explicitly fenced.
    single<MlsProviderStateReaderFactory> { UnavailableMlsProviderStateReaderFactory }
    single<MlsNativeReceiveAdapter> { UnavailableMlsNativeReceiveAdapter }
    single<MlsNativeOutgoingAdapter> { UnavailableMlsNativeOutgoingAdapter }
    single<NativeIdTokenSource> { UnsupportedNativeIdTokenSource }

    single<CoroutineDispatcher>(named(IO_DISPATCHER)) { Dispatchers.IO }
    single<DevicePreferencesDataSource> { JvmDevicePreferencesDataSource() }
    single<NetworkMonitor> { JvmNetworkMonitor(scope = get(named(APPLICATION_SCOPE))) }
    // The JDK has no video toolkit: a desktop video is sent exactly as it was picked, within the
    // file limit, and the editor says so before the send (ADR 0044). Nothing is bundled and
    // nothing has to be installed.
    single<VideoInspector> { NoVideoInspector }
    single<VideoToolkit> { NoVideoToolkit }
    single<VideoTranscoder> { NoVideoTranscoder }
    single<AudioInspector> { JvmAudioInspector }
    single<VoiceRecorder> { JvmVoiceRecorder(files = get(), scope = get(named(APPLICATION_SCOPE))) }
    // Desktop computers rarely know where they are: the location picker starts from the map.
    single<DeviceLocationProvider> { UnsupportedDeviceLocationProvider }
    single<StickerBackgroundRemover> { JvmStickerBackgroundRemover }
    // Desktop has no OS push channel: messages are announced inside the window (ADR 0013).
    single<PushMessaging> { UnsupportedPushMessaging }
    // Native desktop notifications + system tray presence (JDK SystemTray/TrayIcon, no extra dep).
    single<DesktopNotificationService> { AwtDesktopNotificationService() }
    single<DeviceIdentity> { JvmDeviceIdentity(preferences = get()) }
    // No camera scanner on Desktop: the invite-link field and "Copy link" cover it (ADR 0047).
    single<QrCodeScanner> { UnsupportedQrCodeScanner }
    // Desktop has no home-screen widgets, but the publisher still needs a sink in the Koin graph.
    single<WidgetSnapshotSink> { NoOpWidgetSnapshotSink }
    single<WidgetReloader> { NoOpWidgetReloader }
}
