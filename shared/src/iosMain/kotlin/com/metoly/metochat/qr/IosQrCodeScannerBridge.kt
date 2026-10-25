@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.qr

/**
 * QR camera scanner implemented in Swift (`iosApp/iosApp/QR/QrCodeScannerBridge.swift`), because
 * `AVCaptureMetadataOutputObjectsDelegate` and the camera permission callbacks are UIKit/AVFoundation
 * APIs. Like `IosLocationBridge` and `IosNativeSignInBridge`, it is injected by the app entry point.
 *
 * Contract for implementations:
 * - Ask for `NSCameraUsageDescription` access on the first scan, never before (R-PERM-1/2).
 * - Present a dismissible scanner over the app, tinted with [IosQrCodeScannerBridge.startScanning]'s
 *   `accentArgb` (`Color.toArgb()`, packed as ARGB).
 * - Invoke exactly one [IosQrCodeScannerCallback] method, on the main thread, once the scan ends.
 */
interface IosQrCodeScannerBridge {

    /** `false` on devices with no camera (e.g. the Simulator). */
    fun isAvailable(): Boolean

    fun startScanning(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: IosQrCodeScannerCallback,
    )
}

/** Swift-facing terminal outcomes of one scan. */
interface IosQrCodeScannerCallback {
    fun onCode(value: String)
    fun onCancelled()
    fun onPermissionDenied()
    fun onUnavailable()
}
