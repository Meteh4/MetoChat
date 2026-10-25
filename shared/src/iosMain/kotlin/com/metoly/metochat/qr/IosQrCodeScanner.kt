@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.qr

import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.qrcode.QrCodeScannerCallback

/** Adapts the Swift scanner bridge to the common [QrCodeScanner] port (ADR 0047). */
internal class IosQrCodeScanner(private val bridge: IosQrCodeScannerBridge) : QrCodeScanner {

    override val isAvailable: Boolean get() = bridge.isAvailable()

    override fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    ) {
        bridge.startScanning(
            accentArgb = accentArgb,
            title = title,
            subtitle = subtitle,
            cancelLabel = cancelLabel,
            callback = object : IosQrCodeScannerCallback {
                override fun onCode(value: String) = callback.onCode(value)
                override fun onCancelled() = callback.onCancelled()
                override fun onPermissionDenied() = callback.onPermissionDenied()
                override fun onUnavailable() = callback.onUnavailable()
            },
        )
    }
}
