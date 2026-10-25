@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.qrcode

import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.qrcode.QrCodeScannerCallback

/** Desktop has no camera scanner UI; the invite-link field is the primary flow there (ADR 0047). */
internal object UnsupportedQrCodeScanner : QrCodeScanner {

    override val isAvailable: Boolean = false

    override fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    ) = callback.onUnavailable()
}
