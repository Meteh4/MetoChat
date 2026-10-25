@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.qr

/** Reed–Solomon block construction and interleaving for QR codewords. */
internal object QrReedSolomon {

    fun addEccAndInterleave(
        data: ByteArray,
        version: Int,
        level: QrErrorCorrectionLevel,
    ): ByteArray {
        val expectedDataCodewords = QrCapacity.dataCodewords(version, level)
        require(data.size == expectedDataCodewords) {
            "Version $version ${level.name} requires $expectedDataCodewords data codewords, got ${data.size}"
        }
        val numBlocks = QrCapacity.blockCount(version, level)
        val eccLen = QrCapacity.eccCodewordsPerBlock(version, level)
        val rawCodewords = QrCapacity.rawDataModules(version) / 8
        val numShortBlocks = numBlocks - rawCodewords % numBlocks
        val shortBlockLen = rawCodewords / numBlocks
        val divisor = divisor(eccLen)

        val blocks = Array(numBlocks) { index ->
            val dataLen = shortBlockLen - eccLen + if (index < numShortBlocks) 0 else 1
            val start = shortDataOffset(shortBlockLen, eccLen, numShortBlocks, index)
            val blockData = data.copyOfRange(start, start + dataLen)
            val ecc = remainder(blockData, divisor)
            ByteArray(shortBlockLen + 1).also { block ->
                blockData.copyInto(block)
                // Short blocks keep one padding slot between data and ECC; the interleave step
                // skips it. Placing ECC at the end of every block makes both layouts identical.
                ecc.copyInto(block, destinationOffset = block.size - eccLen)
            }
        }

        val result = ByteArray(rawCodewords)
        var resultIndex = 0
        for (i in 0 until shortBlockLen + 1) {
            for (j in blocks.indices) {
                // Short blocks have one padding byte that is not part of the symbol.
                if (i != shortBlockLen - eccLen || j >= numShortBlocks) {
                    result[resultIndex++] = blocks[j][i]
                }
            }
        }
        check(resultIndex == rawCodewords) {
            "Interleaving produced $resultIndex of $rawCodewords required codewords"
        }
        return result
    }

    /** Start of block [index] in the data codewords; short blocks come first. */
    private fun shortDataOffset(shortBlockLen: Int, eccLen: Int, numShortBlocks: Int, index: Int): Int {
        val shortDataLen = shortBlockLen - eccLen
        return if (index < numShortBlocks) {
            index * shortDataLen
        } else {
            numShortBlocks * shortDataLen + (index - numShortBlocks) * (shortDataLen + 1)
        }
    }

    private fun divisor(degree: Int): ByteArray {
        val result = ByteArray(degree).also { it[degree - 1] = 1 }
        var root = 1
        repeat(degree) {
            for (j in result.indices) {
                result[j] = multiply(result[j].toInt() and 0xFF, root).toByte()
                if (j + 1 < result.size) {
                    result[j] = (result[j].toInt() xor result[j + 1].toInt()).toByte()
                }
            }
            root = multiply(root, 0x02)
        }
        return result
    }

    private fun remainder(data: ByteArray, divisor: ByteArray): ByteArray {
        val result = ByteArray(divisor.size)
        for (byte in data) {
            val factor = (byte.toInt() and 0xFF) xor (result[0].toInt() and 0xFF)
            result.copyInto(result, destinationOffset = 0, startIndex = 1, endIndex = result.size)
            result[result.size - 1] = 0
            for (i in result.indices) {
                result[i] = (result[i].toInt() and 0xFF xor
                    multiply(divisor[i].toInt() and 0xFF, factor)).toByte()
            }
        }
        return result
    }

    /** Multiplication in GF(2^8) with the QR primitive polynomial x^8+x^4+x^3+x^2+1 (0x11D). */
    private fun multiply(x: Int, y: Int): Int {
        var result = 0
        for (i in 7 downTo 0) {
            result = (result shl 1) xor ((result ushr 7) * 0x11D)
            result = result xor ((y ushr i) and 1) * x
        }
        return result and 0xFF
    }
}
