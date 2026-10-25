@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.qrcode

import android.content.Context
import android.content.pm.PackageManager
import co.touchlab.kermit.Logger
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.qrcode.QrCodeScannerCallback

/**
 * Google Play services' ML Kit code scanner: a complete camera UI supplied by Play services, so
 * the app asks for **no `CAMERA` permission** and ships no barcode model (ADR 0047, R-PERM-4).
 * The scanner module may still be missing on a device; [startScan] then reports `onUnavailable`
 * and the UI offers the permission-free "paste an invite link" fallback.
 */
internal class AndroidQrCodeScanner(private val context: Context) : QrCodeScanner {

    override val isAvailable: Boolean
        get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) &&
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    override fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    ) {
        // Play services owns its scanner UI and does not accept app colors or labels.
        val scanner = try {
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build()
            GmsBarcodeScanning.getClient(context, options)
        } catch (error: Exception) {
            Logger.withTag("QrCodeScanner").w { "Google code scanner is unavailable: ${error.message}" }
            callback.onUnavailable()
            return
        }
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                // A binary/empty QR was still scanned; pass an empty value so validation can
                // explain that it is not an invite instead of treating the scan as a cancellation.
                callback.onCode(barcode.rawValue.orEmpty())
            }
            .addOnCanceledListener { callback.onCancelled() }
            .addOnFailureListener { error ->
                // No PII: the error text is an English, device-side diagnostic only.
                Logger.withTag("QrCodeScanner").w { "Google code scan failed: ${error.message}" }
                callback.onUnavailable()
            }
    }
}
