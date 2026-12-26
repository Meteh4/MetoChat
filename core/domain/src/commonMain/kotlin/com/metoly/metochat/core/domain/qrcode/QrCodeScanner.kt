@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.qrcode

/**
 * A device camera QR scanner (R-PERM-5: device capabilities are domain ports).
 *
 * The scanner owns its own camera UI — Google Play services' code scanner on Android and a native
 * `AVCaptureSession` sheet on iOS — so no feature module needs a camera preview, a barcode model
 * or a `CAMERA` permission on Android. Platforms without a camera UI bind the `Unsupported…`
 * implementation and the feature hides the Scan action instead of failing at runtime.
 *
 * Contract for implementations:
 * - [startScan] is called on the main thread, after an explicit user action (R-PERM-1).
 * - Exactly one terminal callback method is invoked, on the main thread: [QrCodeScannerCallback.onCode],
 *   [QrCodeScannerCallback.onCancelled], [QrCodeScannerCallback.onPermissionDenied] or
 *   [QrCodeScannerCallback.onUnavailable].
 * - The raw value is **untrusted**; callers validate it with `UserInviteLink.parse` before use.
 */
public interface QrCodeScanner {

    /** `false` where the platform has no scanner UI; the UI then hides the Scan action. */
    public val isAvailable: Boolean

    /**
     * Starts the scanner. [accentArgb] is the theme's primary color packed by `Color.toArgb()`;
     * platforms whose scanner UI can be tinted use it, the others ignore it. The three labels are
     * resolved from Compose Resources by the feature before crossing into a native camera sheet
     * (R-LANG-3); system-owned scanner UIs may ignore them.
     */
    public fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    )
}

/** Terminal outcomes of one scan. Implementations call exactly one of these. */
public interface QrCodeScannerCallback {

    /** A code was read; [value] is the raw, unvalidated text. */
    public fun onCode(value: String)

    /** The user dismissed the scanner without reading a code. */
    public fun onCancelled()

    /** Camera access was refused; the UI can offer the app's page in system settings (R-PERM-2). */
    public fun onPermissionDenied()

    /** The camera or scanner module is unavailable (no Play services, no camera, setup failure). */
    public fun onUnavailable()
}
