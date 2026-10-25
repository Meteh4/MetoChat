@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

/**
 * Integer physical-pixel geometry for a QR symbol.
 *
 * QR modules must never land on fractional pixels: filtering a fractional edge can turn one dark
 * module into two grey columns and makes small or photographed codes needlessly fragile. The
 * complete symbol, including its four-module quiet zone, is centred; at most one residual pixel is
 * distributed asymmetrically when the canvas size is odd.
 */
internal class QrCodePixelLayout(
    val canvasSize: Int,
    val matrixSize: Int,
    val quietZoneModules: Int,
    val moduleSize: Int,
    val symbolOrigin: Int,
) {
    val matrixOrigin: Int = symbolOrigin + quietZoneModules * moduleSize
    val matrixSizePixels: Int = matrixSize * moduleSize
    val symbolSizePixels: Int = (matrixSize + quietZoneModules * 2) * moduleSize
    val trailingPixels: Int = canvasSize - symbolOrigin - symbolSizePixels

    fun moduleOffset(index: Int): Int {
        require(index in 0 until matrixSize) { "Module index $index is outside a $matrixSize-module QR matrix" }
        return matrixOrigin + index * moduleSize
    }
}

/** Returns `null` only when the canvas cannot give every module at least one physical pixel. */
internal fun qrCodePixelLayout(
    canvasSize: Int,
    matrixSize: Int,
    quietZoneModules: Int,
): QrCodePixelLayout? {
    require(canvasSize >= 0) { "Canvas size must not be negative" }
    require(matrixSize > 0) { "QR matrix size must be positive" }
    require(quietZoneModules >= 0) { "Quiet zone must not be negative" }

    val totalModules = matrixSize.toLong() + quietZoneModules.toLong() * 2L
    val moduleSize = (canvasSize.toLong() / totalModules).toInt()
    if (moduleSize == 0) return null

    val symbolSize = (totalModules * moduleSize).toInt()
    return QrCodePixelLayout(
        canvasSize = canvasSize,
        matrixSize = matrixSize,
        quietZoneModules = quietZoneModules,
        moduleSize = moduleSize,
        symbolOrigin = (canvasSize - symbolSize) / 2,
    )
}
