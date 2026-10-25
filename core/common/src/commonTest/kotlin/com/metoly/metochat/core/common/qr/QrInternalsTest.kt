@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.qr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class QrInternalsTest {

    @Test
    fun capacityAndBlockTablesPartitionEveryVersionExactly() {
        for (version in 1..40) {
            for (level in QrErrorCorrectionLevel.entries) {
                val rawCodewords = QrCapacity.rawDataModules(version) / 8
                val dataCodewords = QrCapacity.dataCodewords(version, level)
                val eccCodewords = QrCapacity.eccCodewordsPerBlock(version, level) *
                    QrCapacity.blockCount(version, level)
                assertEquals(rawCodewords, dataCodewords + eccCodewords, "version=$version level=$level")
                assertTrue(dataCodewords > 0)
            }
        }
    }

    @Test
    fun reedSolomonInterleavingFillsTheRawSymbolAcrossVersionBands() {
        for (version in listOf(1, 2, 7, 10, 27, 40)) {
            for (level in QrErrorCorrectionLevel.entries) {
                val data = ByteArray(QrCapacity.dataCodewords(version, level)) { index ->
                    (index * 149 + version * 17 + level.ordinal).toByte()
                }
                val interleaved = QrReedSolomon.addEccAndInterleave(data, version, level)
                assertEquals(QrCapacity.rawDataModules(version) / 8, interleaved.size)
            }
        }
    }

    @Test
    fun invalidVersionsAndWrongBlockInputAreRejected() {
        assertFailsWith<IllegalArgumentException> { QrCapacity.rawDataModules(0) }
        assertFailsWith<IllegalArgumentException> { QrCapacity.rawDataModules(41) }
        assertFailsWith<IllegalArgumentException> {
            QrReedSolomon.addEccAndInterleave(ByteArray(1), 1, QrErrorCorrectionLevel.Low)
        }
    }
}
