@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.qr

/** Function patterns, data placement, masks and penalty selection for one QR symbol. */
internal object QrSymbolBuilder {

    fun draw(version: Int, level: QrErrorCorrectionLevel, codewords: ByteArray): QrCode {
        val size = version * 4 + 17
        val modules = BooleanArray(size * size)
        val function = BooleanArray(size * size)

        fun setFunction(x: Int, y: Int, dark: Boolean) {
            modules[y * size + x] = dark
            function[y * size + x] = true
        }

        // Timing patterns (overwritten by the finder patterns at the corners).
        for (i in 0 until size) {
            setFunction(6, i, i % 2 == 0)
            setFunction(i, 6, i % 2 == 0)
        }
        drawFinder(3, 3, size, ::setFunction)
        drawFinder(size - 4, 3, size, ::setFunction)
        drawFinder(3, size - 4, size, ::setFunction)

        val align = alignmentPositions(version, size)
        for (i in align.indices) {
            for (j in align.indices) {
                val finderCorner = (i == 0 && j == 0) || (i == 0 && j == align.lastIndex) ||
                    (i == align.lastIndex && j == 0)
                if (!finderCorner) drawAlignment(align[i], align[j], size, ::setFunction)
            }
        }
        // Dummy format bits and version information are function modules too.
        drawFormat(0, level, size, ::setFunction)
        drawVersion(version, size, ::setFunction)
        placeData(size, codewords, modules, function)

        var bestMask = 0
        var bestPenalty = Long.MAX_VALUE
        for (mask in 0..7) {
            applyMask(mask, size, modules, function)
            drawFormat(mask, level, size, ::setFunction)
            val penalty = penaltyScore(size, modules)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
            }
            applyMask(mask, size, modules, function) // XOR: applying twice restores the data.
        }
        applyMask(bestMask, size, modules, function)
        drawFormat(bestMask, level, size, ::setFunction)
        return QrCode(version = version, size = size, mask = bestMask, modules = modules)
    }

    /** Zigzag data placement, right to left, two columns at a time. */
    private fun placeData(size: Int, codewords: ByteArray, modules: BooleanArray, function: BooleanArray) {
        var bitIndex = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            val upward = (right + 1) and 2 == 0
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val y = if (upward) size - 1 - vert else vert
                    val index = y * size + x
                    if (!function[index] && bitIndex < codewords.size * 8) {
                        val byte = codewords[bitIndex ushr 3].toInt() and 0xFF
                        modules[index] = (byte ushr (7 - (bitIndex and 7))) and 1 != 0
                        bitIndex++
                    }
                }
            }
            right -= 2
        }
        check(bitIndex == codewords.size * 8) {
            "QR matrix accepted $bitIndex of ${codewords.size * 8} required data bits"
        }
    }

    private fun drawFinder(x: Int, y: Int, size: Int, set: (Int, Int, Boolean) -> Unit) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val xx = x + dx
                val yy = y + dy
                if (xx in 0 until size && yy in 0 until size) {
                    val distance = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    set(xx, yy, distance != 2 && distance != 4)
                }
            }
        }
    }

    private fun drawAlignment(x: Int, y: Int, size: Int, set: (Int, Int, Boolean) -> Unit) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val xx = x + dx
                val yy = y + dy
                if (xx in 0 until size && yy in 0 until size) {
                    set(xx, yy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
                }
            }
        }
    }

    private fun alignmentPositions(version: Int, size: Int): IntArray {
        if (version == 1) return intArrayOf()
        val count = version / 7 + 2
        val step = if (version == 32) 26 else (version * 4 + count * 2 + 1) / (count * 2 - 2) * 2
        val result = IntArray(count)
        result[0] = 6
        var position = size - 7
        for (i in count - 1 downTo 1) {
            result[i] = position
            position -= step
        }
        return result
    }

    private fun drawFormat(mask: Int, level: QrErrorCorrectionLevel, size: Int, set: (Int, Int, Boolean) -> Unit) {
        val data = (level.formatBits shl 3) or mask
        var remainder = data
        repeat(10) { remainder = (remainder shl 1) xor ((remainder ushr 9) * 0x537) }
        val bits = ((data shl 10) or remainder) xor 0x5412
        fun bit(i: Int): Boolean = (bits ushr i) and 1 != 0

        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6))
        set(8, 8, bit(7))
        set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))

        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true) // The permanently dark module.
    }

    private fun drawVersion(version: Int, size: Int, set: (Int, Int, Boolean) -> Unit) {
        if (version < 7) return
        var remainder = version
        repeat(12) { remainder = (remainder shl 1) xor ((remainder ushr 11) * 0x1F25) }
        val bits = (version shl 12) or remainder
        for (i in 0 until 18) {
            val dark = (bits ushr i) and 1 != 0
            val a = size - 11 + i % 3
            val b = i / 3
            set(a, b, dark)
            set(b, a, dark)
        }
    }

    private fun applyMask(mask: Int, size: Int, modules: BooleanArray, function: BooleanArray) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> x * y % 2 + x * y % 3 == 0
                    6 -> (x * y % 2 + x * y % 3) % 2 == 0
                    else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                }
                val index = y * size + x
                if (!function[index] && invert) modules[index] = !modules[index]
            }
        }
    }

    /** ISO/IEC 18004 mask penalties N1..N4. */
    private fun penaltyScore(size: Int, modules: BooleanArray): Long {
        var result = 0L
        fun dark(x: Int, y: Int): Boolean = modules[y * size + x]

        /** N1 (long runs) and N3 (finder-like patterns) along one row or column. */
        fun linePenalty(colorAt: (Int) -> Boolean): Long {
            var score = 0L
            val history = IntArray(7)
            var runColor = false
            var runLength = 0
            for (i in 0 until size) {
                val color = colorAt(i)
                if (color == runColor) {
                    runLength++
                    if (runLength == 5) score += PENALTY_N1 else if (runLength > 5) score++
                } else {
                    addRunHistory(runLength, history, size)
                    if (!runColor) score += countPatterns(history) * PENALTY_N3
                    runColor = color
                    runLength = 1
                }
            }
            if (runColor) {
                addRunHistory(runLength, history, size)
                runLength = 0
            }
            addRunHistory(runLength + size, history, size) // Light border after the last run.
            return score + countPatterns(history) * PENALTY_N3
        }

        for (y in 0 until size) result += linePenalty { x -> dark(x, y) }
        for (x in 0 until size) result += linePenalty { y -> dark(x, y) }
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val color = dark(x, y)
                if (color == dark(x + 1, y) && color == dark(x, y + 1) && color == dark(x + 1, y + 1)) {
                    result += PENALTY_N2
                }
            }
        }
        var darkCount = 0
        for (module in modules) if (module) darkCount++
        val total = size * size
        val k = (kotlin.math.abs(darkCount * 20 - total * 10) + total - 1) / total - 1
        return result + k * PENALTY_N4
    }

    private fun addRunHistory(runLength: Int, history: IntArray, size: Int) {
        var length = runLength
        if (history[0] == 0) length += size // Light border before the first run.
        for (i in history.lastIndex downTo 1) history[i] = history[i - 1]
        history[0] = length
    }

    /** Counts the 1:1:3:1:1 finder-like patterns with four light modules on either side. */
    private fun countPatterns(history: IntArray): Int {
        val n = history[1]
        val core = n > 0 && history[2] == n && history[3] == n * 3 && history[4] == n && history[5] == n
        return (if (core && history[0] >= n * 4 && history[6] >= n) 1 else 0) +
            (if (core && history[6] >= n * 4 && history[0] >= n) 1 else 0)
    }

    private const val PENALTY_N1: Int = 3
    private const val PENALTY_N2: Int = 3
    private const val PENALTY_N3: Int = 40
    private const val PENALTY_N4: Int = 10
}
