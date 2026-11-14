@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import dev.whyoleg.cryptography.BinarySize.Companion.bits
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.CryptographyProviderApi
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.operations.HashFunction
import dev.whyoleg.cryptography.random.CryptographyRandom

/**
 * The primitives MetoChat's message sealing is built from (ADR 0048).
 *
 * This module does not implement cryptography itself: every operation is delegated to
 * [CryptographyProvider.Default], which is the platform's own audited implementation —
 * JCA/Conscrypt on Android, CryptoKit/CommonCrypto on iOS, JCA on the Desktop JVM. The algorithm
 * choice is made once, here:
 *
 * - **ECDH on NIST P-256** for key agreement. Signal uses X25519; P-256 is used
 *   because it is the curve every target provider supports (Android's Conscrypt exposes XDH only
 *   from API 33, so P-256 keeps API 24 devices working).
 * - **HKDF-SHA256** for the root, chain and message key schedule.
 * - **PBKDF2-SHA256** for the key-backup password.
 * - **AES-256-GCM** for the sealed payload and the backup bundle.
 *
 * Key material crosses this boundary as raw bytes; Base64 is the storage/transport
 * representation ([Bytes]) and never leaks into the protocol logic.
 */
@OptIn(DelicateCryptographyApi::class, CryptographyProviderApi::class)
internal object CryptoPrimitives {

    private val provider: CryptographyProvider = CryptographyProvider.Default
    private val ecdh = provider.get(ECDH)
    private val hkdfAlgorithm = provider.get(HKDF)
    private val hmacAlgorithm = provider.get(HMAC)
    private val pbkdf2Algorithm = provider.get(PBKDF2)
    private val aesGcm = provider.get(AES.GCM)

    /** A P-256 key pair as raw bytes: an uncompressed point and a fixed-size scalar. */
    class KeyPairRaw(val publicKey: ByteArray, val privateKey: ByteArray)

    /**
     * A fresh key pair. Generation is `*Blocking` like the rest of this object: the callers here are
     * not suspending (a message is sealed inside a synchronous path), and every provider implements
     * the blocking form — `generateKey()` is the `suspend` one and is what the iOS target rejects.
     */
    fun generateKeyPair(): KeyPairRaw {
        val pair = ecdh.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
        return KeyPairRaw(
            publicKey = pair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW.Uncompressed),
            privateKey = pair.privateKey.encodeToByteArrayBlocking(EC.PrivateKey.Format.RAW),
        )
    }

    /** ECDH: the shared secret of [privateKey] and [publicKey], equal on both sides of the pair. */
    fun sharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        val private = ecdh.privateKeyDecoder(EC.Curve.P256)
            .decodeFromByteArrayBlocking(EC.PrivateKey.Format.RAW, privateKey)
        val public = ecdh.publicKeyDecoder(EC.Curve.P256)
            .decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW.Uncompressed, publicKey)
        return private.sharedSecretGenerator().generateSharedSecretToByteArrayBlocking(public)
    }

    /** HKDF-SHA256 over [inputKeyMaterial], producing [sizeBytes] bytes bound to [info]. */
    fun hkdf(inputKeyMaterial: ByteArray, salt: ByteArray, info: String, sizeBytes: Int): ByteArray =
        hkdfAlgorithm.secretDerivation(
            digest = SHA256,
            outputSize = (sizeBytes * 8).bits,
            salt = salt,
            info = info.encodeToByteArray(),
        ).deriveSecretToByteArrayBlocking(inputKeyMaterial)

    /** PBKDF2-SHA256 over [password]; the work factor of the key backup (OWASP: 600k for SHA-256). */
    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, sizeBytes: Int): ByteArray =
        pbkdf2Algorithm.secretDerivation(
            digest = SHA256,
            iterations = iterations,
            outputSize = (sizeBytes * 8).bits,
            salt = salt,
        ).deriveSecretToByteArrayBlocking(password)

    /**
     * AES-256-GCM seal. The IV is supplied by the caller because it is part of the stored row: a
     * message key is used exactly once, so a fresh random IV can never repeat under a key.
     */
    fun seal(key: ByteArray, iv: ByteArray, plaintext: ByteArray, associatedData: ByteArray): ByteArray =
        aesGcm.keyDecoder()
            .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
            .cipher()
            .encryptWithIvBlocking(iv, plaintext, associatedData)

    /** AES-256-GCM open; throws when the tag does not verify (tampered, truncated or wrong key). */
    fun open(key: ByteArray, iv: ByteArray, ciphertext: ByteArray, associatedData: ByteArray): ByteArray =
        aesGcm.keyDecoder()
            .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
            .cipher()
            .decryptWithIvBlocking(iv, ciphertext, associatedData)

    fun randomBytes(size: Int): ByteArray = CryptographyRandom.nextBytes(size)

    fun sha256(bytes: ByteArray): ByteArray = provider.get(SHA256).hasher().hashBlocking(bytes)

    /** A running SHA-256 over a stream of writes, for digests that must not hold the file in memory. */
    fun sha256Stream(): HashFunction = provider.get(SHA256).hasher().createHashFunction()

    /**
     * HMAC-SHA256 (RFC 2104) under a raw key, delegated to the platform provider like every other primitive here.
     *
     * The attachment manifest's final tag is the only caller: it binds a manifest to the file key that sealed the object, so a
     * server that edits a chunk count, a size or an object path cannot produce a manifest that verifies. GCM tags alone cannot do
     * this job — they authenticate chunks, and the manifest is the thing that says how many chunks there should be.
     */
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        hmacAlgorithm.keyDecoder(SHA256).decodeFromByteArrayBlocking(HMAC.Key.Format.RAW, key)
            .signatureGenerator()
            .generateSignatureBlocking(data)

    /** Constant-time verification of an HMAC-SHA256 tag: `false` for any mismatch, never an exception. */
    fun hmacSha256Verifies(key: ByteArray, data: ByteArray, tag: ByteArray): Boolean =
        hmacAlgorithm.keyDecoder(SHA256).decodeFromByteArrayBlocking(HMAC.Key.Format.RAW, key)
            .signatureVerifier()
            .tryVerifySignatureBlocking(data, tag)
}
