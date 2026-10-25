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
    fun everyCorrectionLevelAcceptsTheBoundedMaximum() {
        for (level in QrErrorCorrectionLevel.entries) {
            val code = QrCodeEncoder.encode("x".repeat(QrCodeEncoder.MAX_PAYLOAD_BYTES), level)
            assertEquals(code.version * 4 + 17, code.size)
            assertTrue(code.size <= 177, "Version 40 is the largest valid symbol")
        }
    }

    @Test
    fun emptyAndOversizedPayloadsAreRejected() {
        assertFailsWith<IllegalArgumentException> { QrCodeEncoder.encode("") }
        assertFailsWith<IllegalArgumentException> {
            QrCodeEncoder.encode("x".repeat(QrCodeEncoder.MAX_PAYLOAD_BYTES + 1))
        }
    }

    private fun String.toBooleanRows(): List<String> = trimIndent().lines().map { row ->
        row.map { if (it == '#') '1' else '0' }.joinToString("")
    }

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
