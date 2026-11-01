package com.metoly.metochat.core.domain.message.usecase

/** The full, canonical 128-bit safety number is compared for both first use and key rotation. */
internal object SafetyNumberComparison {
    private const val NUMBER_LENGTH = 32

    fun matches(expected: String, entered: String): Boolean {
        if (expected.length != NUMBER_LENGTH || expected.any { it !in '0'..'9' && it !in 'A'..'F' }) return false
        // Only the separators we actually display/read out are ignored. A scanned URL or an
        // unexpected code is not a safety number, even if it contains the same hex characters.
        if (entered.any { it != ' ' && it != '-' && it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
            return false
        }
        return entered.filter { it != ' ' && it != '-' }.uppercase() == expected
    }
}
