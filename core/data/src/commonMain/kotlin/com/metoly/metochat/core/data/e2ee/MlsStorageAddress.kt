@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * Canonical, binary-safe SQLite representation of one OpenMLS storage-address component.
 *
 * OpenMLS labels and keys are serialized bytes, not text. The Rust provider must therefore pass
 * those bytes unchanged to the host boundary; this representation is used only at the Kotlin/Room
 * boundary. Lower-case hexadecimal is deliberately boring and dependency-free: every byte maps to
 * exactly two ASCII characters, so no UTF-8 replacement, Unicode normalization, NUL handling, or
 * delimiter ambiguity can change the `(label, key)` namespace.
 */
internal fun canonicalMlsStorageComponent(bytes: ByteArray): String {
    val digits = "0123456789abcdef"
    return buildString(bytes.size * 2) {
        bytes.forEach { byte ->
            val value = byte.toInt() and 0xff
            append(digits[value ushr 4])
            append(digits[value and 0x0f])
        }
    }
}
