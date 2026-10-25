@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.qr

/**
 * A QR code symbol: a square matrix of dark/light modules, without a quiet zone.
 *
 * The quiet zone is a **rendering** concern (the composable that draws this adds four light
 * modules around it), so the matrix stays the pure, platform-independent output of the encoder.
 * This class lives in `core:common`: it depends on nothing but the Kotlin standard library, so it
 * runs identically on Android, iOS and Desktop and can be unit-tested in `commonTest`.
 *
 * @property version the ISO/IEC 18004 symbol version (1..40).
 * @property size the side length in modules (`version * 4 + 17`).
 */
public class QrCode internal constructor(
    public val version: Int,
    public val size: Int,
    public val mask: Int,
    private val modules: BooleanArray,
) {

    /** `true` when the module at column [x], row [y] is dark. Coordinates are 0-based. */
    public operator fun get(x: Int, y: Int): Boolean {
        require(x in 0 until size && y in 0 until size) { "QR module outside the symbol" }
        return modules[y * size + x]
    }

    /** Row-major `0`/`1` rows, used by tests and diagnostics. */
    override fun toString(): String = buildString(size * (size + 1)) {
        for (y in 0 until size) {
            for (x in 0 until size) append(if (get(x, y)) '1' else '0')
            append('\n')
        }
    }
}

/** Reed–Solomon error correction capacity of a symbol (ISO/IEC 18004, tables 9 and 13–22). */
public enum class QrErrorCorrectionLevel(internal val formatBits: Int) {
    /** ~7% of codewords can be restored. */
    Low(1),

    /** ~15%. */
    Medium(0),

    /** ~25%. Chosen for invite codes: screen glare leaves room to recover. */
    Quartile(3),

    /** ~30%. */
    High(2),
}
