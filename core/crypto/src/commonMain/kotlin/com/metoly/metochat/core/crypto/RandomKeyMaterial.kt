package com.metoly.metochat.core.crypto

/**
 * Cryptographically secure random bytes, for a caller that owns the storage of a key rather than the key itself (P01-015).
 *
 * The primitive stays in `core/crypto`, where every other use of it lives; a record master key must come
 * from the same source as the identities and file keys, not from a second random number generator that happens to compile.
 */
public fun randomKeyMaterial(sizeBytes: Int): ByteArray {
    require(sizeBytes > 0) { "A key is at least one byte" }
    return CryptoPrimitives.randomBytes(sizeBytes)
}
