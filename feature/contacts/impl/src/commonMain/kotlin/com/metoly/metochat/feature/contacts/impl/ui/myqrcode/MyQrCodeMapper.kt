@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

import com.metoly.metochat.core.common.qr.QrCode
import kotlinx.collections.immutable.toImmutableList

/** Turns the pure encoder output into the stable UI model (R-PERF-8: done once, in the ViewModel). */
internal fun QrCode.toQrCodeUi(): QrCodeUi {
    val darkModules = ArrayList<Int>(size * size / 2)
    for (y in 0 until size) {
        for (x in 0 until size) {
            if (get(x, y)) darkModules += y * size + x
        }
    }
    return QrCodeUi(size = size, darkModules = darkModules.toImmutableList())
}
