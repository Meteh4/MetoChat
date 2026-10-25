@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.di

import org.koin.core.module.Module

/**
 * Platform specific data bindings: the
 * [com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource], the media toolkits
 * ([com.metoly.metochat.core.data.media.VideoInspector],
 * [com.metoly.metochat.core.domain.media.video.VideoToolkit],
 * [com.metoly.metochat.core.data.media.VideoTranscoder],
 * [com.metoly.metochat.core.domain.media.recording.VoiceRecorder]), the
 * [com.metoly.metochat.core.data.location.DeviceLocationProvider], the
 * [com.metoly.metochat.core.domain.qrcode.QrCodeScanner], the
 * [com.metoly.metochat.core.data.settings.DevicePreferencesDataSource], the
 * [com.metoly.metochat.core.data.connectivity.NetworkMonitor] and the [IO_DISPATCHER].
 */
internal expect val platformDataModule: Module

/** Koin qualifier of the dispatcher for blocking file work (`Dispatchers.IO`). */
internal const val IO_DISPATCHER: String = "IoDispatcher"
