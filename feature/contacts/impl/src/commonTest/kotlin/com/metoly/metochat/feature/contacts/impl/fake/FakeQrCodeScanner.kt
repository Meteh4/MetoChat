@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.fake

import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.qrcode.QrCodeScannerCallback

class FakeQrCodeScanner(override var isAvailable: Boolean = true) : QrCodeScanner {
    var starts: Int = 0
        private set
    var accentArgb: Long? = null
        private set
    private var callback: QrCodeScannerCallback? = null

    override fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    ) {
        starts++
        this.accentArgb = accentArgb
        this.callback = callback
    }

    fun code(value: String) {
        callback?.onCode(value)
        callback = null
    }

    fun cancel() {
        callback?.onCancelled()
        callback = null
    }

    fun denyPermission() {
        callback?.onPermissionDenied()
        callback = null
    }

    fun unavailable() {
        callback?.onUnavailable()
        callback = null
    }
}
