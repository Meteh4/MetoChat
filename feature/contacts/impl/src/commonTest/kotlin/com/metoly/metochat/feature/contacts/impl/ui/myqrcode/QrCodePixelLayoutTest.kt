@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrCodePixelLayoutTest {

    @Test
    fun modulesAndQuietZoneAlwaysUseWholePhysicalPixels() {
        // Version 3 (29 modules), four-module quiet zone, deliberately odd canvas width.
        val layout = requireNotNull(qrCodePixelLayout(canvasSize = 305, matrixSize = 29, quietZoneModules = 4))

        assertEquals(8, layout.moduleSize)
        assertEquals(4, layout.symbolOrigin)
        assertEquals(36, layout.matrixOrigin)
        assertEquals(232, layout.matrixSizePixels)
        assertEquals(5, layout.trailingPixels)
        assertEquals(36, layout.moduleOffset(0))
        assertEquals(260, layout.moduleOffset(28))
        assertTrue(kotlin.math.abs(layout.symbolOrigin - layout.trailingPixels) <= 1)
    }

    @Test
    fun allModuleRectanglesAreContiguousAndRemainInsideQuietZone() {
        val layout = requireNotNull(qrCodePixelLayout(canvasSize = 244, matrixSize = 29, quietZoneModules = 4))

        for (module in 0 until layout.matrixSize - 1) {
            assertEquals(layout.moduleSize, layout.moduleOffset(module + 1) - layout.moduleOffset(module))
        }
        val leftQuietZone = layout.matrixOrigin - layout.symbolOrigin
        val rightMatrixEdge = layout.moduleOffset(layout.matrixSize - 1) + layout.moduleSize
        val rightQuietZone = layout.symbolOrigin + layout.symbolSizePixels - rightMatrixEdge
        assertEquals(4 * layout.moduleSize, leftQuietZone)
        assertEquals(leftQuietZone, rightQuietZone)
    }

    @Test
    fun canvasTooSmallForOnePixelPerModuleDoesNotDrawAPartialCode() {
        assertNull(qrCodePixelLayout(canvasSize = 36, matrixSize = 29, quietZoneModules = 4))
    }

    @Test
    fun invalidGeometryIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            qrCodePixelLayout(canvasSize = -1, matrixSize = 29, quietZoneModules = 4)
        }
        assertFailsWith<IllegalArgumentException> {
            qrCodePixelLayout(canvasSize = 244, matrixSize = 0, quietZoneModules = 4)
        }
        assertFailsWith<IllegalArgumentException> {
            qrCodePixelLayout(canvasSize = 244, matrixSize = 29, quietZoneModules = -1)
        }
    }
}
