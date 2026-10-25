@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.qr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Reference matrices below were produced by this encoder and **decoded back** with OpenCV's
 * `QRCodeDetector` (byte mode, level Q); they also match `python-qrcode`'s matrix for the same
 * payloads. A QR code that merely "looks like one" is not enough — these vectors pin the exact
 * data, Reed–Solomon, mask and format bits, so a table or bit-order regression fails the build.
 */
class QrCodeTest {

    @Test
    fun inviteLinkMatchesTheReferenceMatrix() {
        assertEquals(
            referenceJanedoe.toBooleanRows(),
            QrCodeEncoder.encode("metochat://user/janedoe").toString().trim().lines(),
        )
    }

    @Test
    fun aSecondInviteLinkMatchesItsOwnReferenceMatrix() {
        val code = QrCodeEncoder.encode("metochat://user/metoly")
        assertEquals(3, code.version)
        assertEquals(29, code.size)
        assertEquals(4, code.mask)
        assertEquals(referenceMetoly.toBooleanRows(), code.toString().trim().lines())
    }

    @Test
    fun encodingIsDeterministic() {
        val first = QrCodeEncoder.encode("metochat://user/janedoe")
        val second = QrCodeEncoder.encode("metochat://user/janedoe")
        assertEquals(first.toString(), second.toString())
    }

    @Test
    fun theSymbolHasTheThreeFinderPatternsAndTheTimingRow() {
        val code = QrCodeEncoder.encode("metochat://user/janedoe")
        assertTrue(code[0, 0] && code[6, 0] && code[0, 6], "Top-left finder corner is dark")
        assertTrue(code[code.size - 1, 0] && code[code.size - 1, 6], "Top-right finder corner is dark")
        assertTrue(code[0, code.size - 1] && code[6, code.size - 1], "Bottom-left finder corner is dark")
        for (i in 8 until code.size - 8) {
            assertEquals(i % 2 == 0, code[6, i], "Vertical timing pattern at $i")
        }
    }

    @Test
    fun aLongerPayloadUsesALargerVersion() {
        val short = QrCodeEncoder.encode("metochat://user/jane")
        val long = QrCodeEncoder.encode("metochat://user/" + "a".repeat(20))
        assertTrue(long.version > short.version)
        assertTrue(long.size > short.size)
    }

    @Test
    fun higherErrorCorrectionNeedsAtLeastAsManyModules() {
        val payload = "metochat://user/janedoe"
        val low = QrCodeEncoder.encode(payload, QrErrorCorrectionLevel.Low)
        val high = QrCodeEncoder.encode(payload, QrErrorCorrectionLevel.High)
        assertTrue(high.size >= low.size)
    }

    @Test
    fun version40ByteCapacitiesMatchTheStandardAtEveryCorrectionLevel() {
        val capacities = mapOf(
            QrErrorCorrectionLevel.Low to 2_953,
            QrErrorCorrectionLevel.Medium to 2_331,
            QrErrorCorrectionLevel.Quartile to 1_663,
            QrErrorCorrectionLevel.High to 1_273,
        )
        for ((level, capacity) in capacities) {
            assertEquals(capacity, QrCodeEncoder.maxPayloadBytes(level))
            val code = QrCodeEncoder.encode("~".repeat(capacity), level)
            assertEquals(40, code.version)
            assertEquals(177, code.size)
        }
    }

    @Test
    fun highVersionSymbolsMatchIndependentGoldenFingerprints() {
        // FNV-1a fingerprints of matrices generated independently with Segno 1.6.6 in forced byte
        // mode. These span version-information, multi-block interleaving and the version-40 limit.
        val vectors = listOf(
            HighVersionVector(bytes = 231, version = 10, mask = 0, fingerprint = 0x3835E9F92CC82C5DuL),
            HighVersionVector(bytes = 1_368, version = 27, mask = 1, fingerprint = 0xEB58115C9DD1FF28uL),
            HighVersionVector(bytes = 2_953, version = 40, mask = 0, fingerprint = 0x33645141AFB418B9uL),
        )
        for (vector in vectors) {
            val code = QrCodeEncoder.encode("~".repeat(vector.bytes), QrErrorCorrectionLevel.Low)
            assertEquals(vector.version, code.version)
            assertEquals(vector.mask, code.mask)
            assertEquals(vector.fingerprint, code.fingerprint())
        }
    }

    @Test
    fun emptyAndLevelSpecificOversizedPayloadsAreRejected() {
        assertFailsWith<IllegalArgumentException> { QrCodeEncoder.encode("") }
        for (level in QrErrorCorrectionLevel.entries) {
            assertFailsWith<IllegalArgumentException> {
                QrCodeEncoder.encode("x".repeat(QrCodeEncoder.maxPayloadBytes(level) + 1), level)
            }
        }
    }

    private fun String.toBooleanRows(): List<String> = trimIndent().lines().map { row ->
        row.map { if (it == '#') '1' else '0' }.joinToString("")
    }

    private fun QrCode.fingerprint(): ULong {
        var hash = 0xCBF29CE484222325uL
        for (y in 0 until size) {
            for (x in 0 until size) {
                hash = (hash xor (if (this[x, y]) 1uL else 0uL)) * 0x100000001B3uL
            }
        }
        return hash
    }

    private class HighVersionVector(
        val bytes: Int,
        val version: Int,
        val mask: Int,
        val fingerprint: ULong,
    )

    private companion object {
        // 29x29, version 3, mask 4, EC Quartile. '#' = dark module, '.' = light module.
        val referenceJanedoe = """
            #######..#...#.#.#.##.#######
            #.....#..#.#..##.#.#..#.....#
            #.###.#.#..#..#####...#.###.#
            #.###.#...#..#..#.#...#.###.#
            #.###.#.#.....#.##..#.#.###.#
            #.....#.#..#.##..#.#..#.....#
            #######.#.#.#.#.#.#.#.#######
            ..........####.##..##........
            .#..#.#.########....##.##.#..
            ###....#.##....##.##..#####.#
            #.##..##.....##.####.#..##..#
            .##.....#.###...#######.##..#
            #.#####.##.#..####..##...#.##
            ##.##...#.#.#.##....#.###.#.#
            .#..#.#.####....##....#.##..#
            #..#.......#########..##.#.#.
            ##.####.#.##...#..#.........#
            #...##.#.#.#.##.#..##..##...#
            ...#..##.#.##...#...####..#.#
            ..#.#..#..#####..##...#..#...
            ###.#.#..#..##.#.#.#######.#.
            ........##.#####.##.#...#.#.#
            #######..##....##.###.#.#...#
            #.....#..###..#.#...#...##...
            #.###.#.####.##.#..#######.##
            #.###.#...##.#....####....##.
            #.###.#...###..#.###.....#.##
            #.....#.#....######.....##.##
            #######..#.####.##....##.#.#.
        """

        // 29x29, version 3, mask 4, EC Quartile.
        val referenceMetoly = """
            #######..##.##..####..#######
            #.....#....#.#.###..#.#.....#
            #.###.#.#..##..#.####.#.###.#
            #.###.#.....#.....##..#.###.#
            #.###.#.##.#.#.##...#.#.###.#
            #.....#.###...###.##..#.....#
            #######.#.#.#.#.#.#.#.#######
            ............#.#..####........
            .#..#.#.#.###.....#..#.##.#..
            #.###..##.#........##...#.#.#
            #...#####..##.#####.##...#..#
            ..#.#....#.####..##..#####..#
            ##..###.#..#.###.#.###.....##
            #..#.#.....##...##..#.###.#.#
            ..#.#####.##.#.#..#.....##..#
            ..##.#.#.#.##.###..#.#.#.#..#
            #.....#.......###...####...##
            #..#....##.###....##...##.#.#
            .....###.###.###...#.###....#
            ...##..#...#.#.######.#.##.#.
            ####..#.#.##..#..#..######.#.
            ........###....#..#.#...#.#.#
            #######......#####.##.#.#...#
            #.....#..###....###.#...##...
            #.###.#.#.#.......########.##
            #.###.#..##.#.#.#..###.....#.
            #.###.#..#....#.####.....####
            #.....#.#..###...###.##.##.##
            #######.....##.###.###.#.#.#.
        """
    }
}
