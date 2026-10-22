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
import com.metoly.metochat.core.data.media.JvmVideoInspector
import com.metoly.metochat.core.data.media.JvmVideoToolkit
import com.metoly.metochat.core.data.media.JvmVideoTranscoder
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.media.recording.JvmVoiceRecorder
import com.metoly.metochat.core.data.notification.AwtDesktopNotificationService
import com.metoly.metochat.core.data.notification.UnsupportedPushMessaging
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.data.settings.JvmDevicePreferencesDataSource
import com.metoly.metochat.core.data.sticker.JvmStickerBackgroundRemover
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.data.user.JvmDeviceIdentity
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.media.video.VideoToolkit
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

// Desktop has no native Google/Apple SDK: OAuth runs in the system browser with a loopback
// redirect + PKCE (RFC 8252). Embedded web views are deliberately not used (Google blocks them).
internal actual val platformDataModule: Module = module {
    single<NativeIdTokenSource> { UnsupportedNativeIdTokenSource }

    single<CoroutineDispatcher>(named(IO_DISPATCHER)) { Dispatchers.IO }
    single<DevicePreferencesDataSource> { JvmDevicePreferencesDataSource() }
    single<NetworkMonitor> { JvmNetworkMonitor(scope = get(named(APPLICATION_SCOPE))) }
    // Videos are read, trimmed, muted and reduced with a local ffmpeg where there is one, and sent
    // as picked where there is not (ADR 0043): nothing is bundled with the app.
    single<VideoInspector> { JvmVideoInspector(ioDispatcher = get(named(IO_DISPATCHER))) }
    single<VideoToolkit> { JvmVideoToolkit(ioDispatcher = get(named(IO_DISPATCHER))) }
    single<VideoTranscoder> { JvmVideoTranscoder(ioDispatcher = get(named(IO_DISPATCHER))) }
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
}
