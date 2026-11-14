@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

/**
 * Minimal preflight for ECDSA P-256 signatures encoded as DER.
 *
 * Some native providers trap rather than return a verification failure for truncated ASN.1. This
 * parser only checks canonical DER structure before untrusted bytes reach the platform verifier; it
 * does not establish that the signature is valid. The platform ECDSA verifier remains authoritative.
 */
internal object P256EcdsaDerSignature {
    fun hasCanonicalStructure(signature: ByteArray): Boolean {
        if (signature.size !in MIN_SIZE..MAX_SIZE) return false

        var position = 0
        fun readByte(): Int? {
            if (position >= signature.size) return null
            return signature[position++].toInt() and 0xFF
        }

        if (readByte() != SEQUENCE_TAG) return false
        val sequenceLength = readByte() ?: return false
        if (sequenceLength >= LONG_FORM_LENGTH || sequenceLength != signature.size - position) return false

        fun readInteger(): Boolean {
            if (readByte() != INTEGER_TAG) return false
            val length = readByte() ?: return false
            if (length !in 1..MAX_INTEGER_SIZE || position + length > signature.size) return false

            val first = signature[position].toInt() and 0xFF
            // DER INTEGERs are signed. ECDSA scalars must be non-negative and non-zero.
            if (first == 0) {
                if (length == 1) return false
                val second = signature[position + 1].toInt() and 0xFF
                if ((second and SIGN_BIT_MASK) == 0) return false // redundant leading zero
            } else if ((first and SIGN_BIT_MASK) != 0) {
                return false
            }

            position += length
            return true
        }

        return readInteger() && readInteger() && position == signature.size
    }

    private const val SEQUENCE_TAG = 0x30
    private const val INTEGER_TAG = 0x02
    private const val LONG_FORM_LENGTH = 0x80
    private const val SIGN_BIT_MASK = 0x80
    private const val MAX_INTEGER_SIZE = 33
    private const val MIN_SIZE = 8
    private const val MAX_SIZE = 72
}
