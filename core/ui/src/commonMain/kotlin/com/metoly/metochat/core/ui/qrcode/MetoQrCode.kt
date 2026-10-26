@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.qrcode

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.theme.MetoQrCodeColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * How many light modules surround a QR symbol. Four is what ISO/IEC 18004 asks for and what a
 * camera needs to find the symbol against whatever is behind the screen.
 */
public const val QR_CODE_QUIET_ZONE_MODULES: Int = 4

/**
 * A QR symbol, drawn the one way this app draws them.
 *
 * The symbol itself comes from `core:common`'s encoder (`QrCode`); this is its rendering, and it is
 * shared so a code looks and measures the same everywhere it appears — the invite screen and the
 * safety-number comparison draw the same object rather than two composables that could drift
 * (R-COMP-55).
 *
 * The theme never tints it: [MetoQrCodeColors] are deliberately fixed, because a code is read by a
 * camera, not by the app's theme, and the quiet zone has to stay opaque. Every module is kept on a
 * whole physical pixel — filtering a fractional edge can turn one dark module into two grey columns
 * and makes a photographed code needlessly fragile.
 *
 * @param matrixSize the symbol's side length in modules.
 * @param darkModules row-major indices (`y * size + x`) of the dark modules.
 * @param contentDescription what a screen reader says instead of the pattern; a QR is meaningless
 *   to it, and the value it encodes is the text beside it.
 * @param maxSize the largest the code may get; where it sits decides how much room it has — a
 *   dialog's code is smaller than the invite screen's.
 */
@Composable
public fun MetoQrCode(
    matrixSize: Int,
    darkModules: List<Int>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    maxSize: Dp = MetoSpacing.qrCodeSize,
) {
    Canvas(
        modifier = modifier
            .widthIn(max = maxSize)
            .fillMaxWidth()
            .aspectRatio(1f)
            .semantics { this.contentDescription = contentDescription },
    ) {
        // `size` here is the canvas, not the matrix: the two are different numbers.
        drawRect(MetoQrCodeColors.Background)
        val canvasSize = size.minDimension.toInt()
        val layout = qrCodePixelLayout(
            canvasSize = canvasSize,
            matrixSize = matrixSize,
            quietZoneModules = QR_CODE_QUIET_ZONE_MODULES,
        ) ?: return@Canvas
        // Keep every edge on an integer physical pixel. The Canvas is square in production, while
        // these insets also keep the symbol centred if a test or preview gives it unequal sides.
        val horizontalInset = (size.width.toInt() - canvasSize) / 2
        val verticalInset = (size.height.toInt() - canvasSize) / 2
        val moduleSize = layout.moduleSize.toFloat()
        for (index in darkModules) {
            val x = index % matrixSize
            val y = index / matrixSize
            drawRect(
                color = MetoQrCodeColors.Foreground,
                topLeft = Offset(
                    x = (horizontalInset + layout.moduleOffset(x)).toFloat(),
                    y = (verticalInset + layout.moduleOffset(y)).toFloat(),
                ),
                size = Size(moduleSize, moduleSize),
            )
        }
    }
}

/**
 * Integer physical-pixel geometry for a QR symbol.
 *
 * QR modules must never land on fractional pixels: filtering a fractional edge can turn one dark
 * module into two grey columns and makes small or photographed codes needlessly fragile. The
 * complete symbol, including its four-module quiet zone, is centred; at most one residual pixel is
 * distributed asymmetrically when the canvas size is odd.
 */
public class QrCodePixelLayout(
    public val canvasSize: Int,
    public val matrixSize: Int,
    public val quietZoneModules: Int,
    public val moduleSize: Int,
    public val symbolOrigin: Int,
) {
    public val matrixOrigin: Int = symbolOrigin + quietZoneModules * moduleSize
    public val matrixSizePixels: Int = matrixSize * moduleSize
    public val symbolSizePixels: Int = (matrixSize + quietZoneModules * 2) * moduleSize
    public val trailingPixels: Int = canvasSize - symbolOrigin - symbolSizePixels

    public fun moduleOffset(index: Int): Int {
        require(index in 0 until matrixSize) { "Module index $index is outside a $matrixSize-module QR matrix" }
        return matrixOrigin + index * moduleSize
    }
}

/** Returns `null` only when the canvas cannot give every module at least one physical pixel. */
public fun qrCodePixelLayout(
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
