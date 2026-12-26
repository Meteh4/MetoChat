@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

/**
 * Pure multiplatform Unicode emoji canonicalizer and UAX #29 emoji grapheme cluster splitter.
 *
 * Operates directly on Unicode scalar code points (`0..0x10FFFF`) without any JVM-only APIs so
 * Android, iOS Kotlin/Native, Desktop JVM, and PostgreSQL enforce identical reaction boundaries.
 */
internal object EmojiGraphemeParser {

    /** Counts Unicode scalar code points in [text], pairing UTF-16 surrogates identically to PostgreSQL `char_length`. */
    fun codePointCount(text: String): Int {
        var count = 0
        var index = 0
        while (index < text.length) {
            index += if (
                text[index].isHighSurrogate() &&
                index + 1 < text.length &&
                text[index + 1].isLowSurrogate()
            ) {
                2
            } else {
                1
            }
            count += 1
        }
        return count
    }

    /**
     * Normalizes text-presentation variation selectors (`U+FE0E` -> `U+FE0F`), removes duplicate
     * selectors, and upgrades bare text-default BMP symbols (such as `❤` -> `❤️`) to canonical RGI
     * emoji presentation so identical reactions never split into two chips on the server.
     */
    fun canonicalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val scalars = toCodePoints(trimmed)
        val normalized = ArrayList<Int>(scalars.size + 1)
        for (cp in scalars) {
            val mapped = if (cp == VS15) VS16 else cp
            if (mapped == VS16 && normalized.lastOrNull() == VS16) continue
            normalized.add(mapped)
        }
        if (normalized.size == 1 && normalized[0] in TextDefaultBmpEmoji) {
            normalized.add(VS16)
        }
        return fromCodePoints(normalized)
    }

    /**
     * Splits [raw] into individual valid RGI/ZWJ emoji grapheme clusters (`1..16` code points each),
     * or returns an empty list if [raw] contains non-emoji characters, whitespace, half-flags, or
     * dangling zero-width joiners.
     */
    fun splitClusters(raw: String): List<String> {
        val canonical = canonicalize(raw)
        if (canonical.isEmpty() || canonical.any(Char::isWhitespace)) return emptyList()
        val cps = toCodePoints(canonical)
        val clusters = ArrayList<String>(2)
        val current = ArrayList<Int>(8)
        var pendingRegionalPair = false
        var afterZwj = false
        var index = 0

        while (index < cps.size) {
            val cp = cps[index]
            if (isKeycapBase(cp)) {
                val consumed = consumeKeycap(cps, index, current, clusters, afterZwj) ?: return emptyList()
                afterZwj = false
                pendingRegionalPair = false
                index += consumed
                continue
            }
            if (cp == ZWJ) {
                if (current.isEmpty() || index + 1 >= cps.size) return emptyList()
                current.add(cp)
                afterZwj = true
                pendingRegionalPair = false
                index += 1
                continue
            }
            if (isEmojiModifierOrMark(cp)) {
                if (current.isEmpty()) return emptyList()
                current.add(cp)
                index += 1
                continue
            }
            if (isRegionalIndicator(cp)) {
                if (pendingRegionalPair) {
                    current.add(cp)
                    pendingRegionalPair = false
                } else {
                    flushIfNeeded(current, clusters, afterZwj)
                    current.add(cp)
                    pendingRegionalPair = true
                }
                afterZwj = false
                index += 1
                continue
            }
            if (isEmojiBase(cp)) {
                flushIfNeeded(current, clusters, afterZwj)
                current.add(cp)
                afterZwj = false
                pendingRegionalPair = false
                index += 1
                continue
            }
            return emptyList()
        }

        if (pendingRegionalPair || afterZwj) return emptyList()
        if (current.isNotEmpty()) clusters.add(fromCodePoints(current))
        return clusters
            .map(::canonicalize)
            .filter { codePointCount(it) in 1..MessageActionPolicy.MAX_REACTION_CODE_POINTS }
    }

    private fun consumeKeycap(
        cps: IntArray,
        index: Int,
        current: MutableList<Int>,
        clusters: MutableList<String>,
        afterZwj: Boolean,
    ): Int? = when {
        index + 1 < cps.size && cps[index + 1] == COMBINING_KEYCAP -> {
            flushIfNeeded(current, clusters, afterZwj)
            current.add(cps[index])
            current.add(COMBINING_KEYCAP)
            2
        }
        index + 2 < cps.size && cps[index + 1] == VS16 && cps[index + 2] == COMBINING_KEYCAP -> {
            flushIfNeeded(current, clusters, afterZwj)
            current.add(cps[index])
            current.add(VS16)
            current.add(COMBINING_KEYCAP)
            3
        }
        else -> null
    }

    private fun flushIfNeeded(
        current: MutableList<Int>,
        clusters: MutableList<String>,
        afterZwj: Boolean,
    ) {
        if (current.isNotEmpty() && !afterZwj) {
            clusters.add(fromCodePoints(current))
            current.clear()
        }
    }

    internal fun toCodePoints(text: String): IntArray {
        val result = IntArray(codePointCount(text))
        var out = 0
        var i = 0
        while (i < text.length) {
            val high = text[i]
            if (high.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                val low = text[i + 1]
                result[out++] = ((high.code - HIGH_SURROGATE_MIN) shl 10) +
                    (low.code - LOW_SURROGATE_MIN) + SUPPLEMENTARY_MIN
                i += 2
            } else {
                result[out++] = high.code
                i += 1
            }
        }
        return result
    }

    internal fun fromCodePoints(codePoints: List<Int>): String = buildString(codePoints.size * 2) {
        for (cp in codePoints) {
            if (cp < SUPPLEMENTARY_MIN) {
                append(cp.toChar())
            } else {
                val offset = cp - SUPPLEMENTARY_MIN
                append(((offset ushr 10) + HIGH_SURROGATE_MIN).toChar())
                append(((offset and TEN_BIT_MASK) + LOW_SURROGATE_MIN).toChar())
            }
        }
    }

    private fun isKeycapBase(cp: Int): Boolean =
        cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isEmojiModifierOrMark(cp: Int): Boolean =
        cp in 0x1F3FB..0x1F3FF || cp == VS16 || cp == VS15 || cp == COMBINING_KEYCAP || cp in 0xE0020..0xE007F

    private fun isEmojiBase(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF ||
            cp in StandaloneBmpEmoji

    private val TextDefaultBmpEmoji = setOf(
        0x2764, 0x2763, 0x2665, 0x2600, 0x2601, 0x26A0,
        0x2708, 0x270C, 0x270D, 0x261D, 0x2620, 0x267B,
        0x267E, 0x2699, 0x2611, 0x203C, 0x2692, 0x26D1,
        0x2744, 0x2622, 0x2623, 0x262E, 0x262F, 0x263A,
        0x2709, 0x270F, 0x2712, 0x2714, 0x2716, 0x27A1,
        0x2B05, 0x2B06, 0x2B07, 0x00A9, 0x00AE, 0x2122,
    )

    private val StandaloneBmpEmoji = setOf(
        0x00A9, 0x00AE, 0x203C, 0x2049, 0x2122, 0x2139, 0x2194, 0x2195,
        0x2196, 0x2197, 0x2198, 0x2199, 0x21A9, 0x21AA, 0x24C2, 0x25AA,
        0x25AB, 0x25B6, 0x25C0, 0x25FB, 0x25FC, 0x25FD, 0x25FE, 0x2934,
        0x2935, 0x3030, 0x303D, 0x3297, 0x3299,
    )

    private const val ZWJ = 0x200D
    private const val VS15 = 0xFE0E
    private const val VS16 = 0xFE0F
    private const val COMBINING_KEYCAP = 0x20E3
    private const val SUPPLEMENTARY_MIN = 0x10000
    private const val HIGH_SURROGATE_MIN = 0xD800
    private const val LOW_SURROGATE_MIN = 0xDC00
    private const val TEN_BIT_MASK = 0x3FF
}
