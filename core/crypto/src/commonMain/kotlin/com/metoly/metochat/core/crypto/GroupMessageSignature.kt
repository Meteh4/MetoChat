@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.CryptographyProviderApi
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256

/** Identifies exactly one group message in exactly one membership epoch. */
public data class GroupMessageSignatureContext(
    val groupId: String,
    val epoch: Long,
    val senderId: String,
    val clientId: String,
)

/** An independent group signing key; its private half may travel only in a self-addressed encrypted envelope. */
public class GroupSigningKeyPair(public val publicKey: String, public val privateKey: String)

/**
 * Sender authentication for group ciphertext, separate from the shared sender encryption key.
 * The public signing key is trustworthy only when delivered in an authenticated group-key
 * envelope tied to the sender and epoch. Verification alone does not authenticate membership,
 * enforce epoch changes, encrypt anything or provide forward secrecy.
 */
@OptIn(DelicateCryptographyApi::class, CryptographyProviderApi::class)
public class GroupMessageSignature {
    private val ecdsa = CryptographyProvider.Default.get(ECDSA)

    /** Generates a fresh P-256 signing key independent of the ECDH identity and other epochs. */
    public fun generateKeyPair(): GroupSigningKeyPair {
        val pair = ecdsa.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
        return GroupSigningKeyPair(
            publicKey = Bytes.encode(pair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.DER)),
            privateKey = Bytes.encode(pair.privateKey.encodeToByteArrayBlocking(EC.PrivateKey.Format.DER)),
        )
    }

    /** Validates a recovered private/public signing pair without exposing a reusable signature. */
    public fun isKeyPair(privateKey: String, publicKey: String): Boolean {
        if (privateKey.isBlank() || privateKey.length > MAX_KEY_CHARS || publicKey.isBlank() || publicKey.length > MAX_KEY_CHARS) return false
        return runCatching {
            val private = ecdsa.privateKeyDecoder(EC.Curve.P256)
                .decodeFromByteArrayBlocking(EC.PrivateKey.Format.DER, Bytes.decode(privateKey))
            val public = ecdsa.publicKeyDecoder(EC.Curve.P256)
                .decodeFromByteArrayBlocking(EC.PublicKey.Format.DER, Bytes.decode(publicKey))
            // This unframed, domain-separated input cannot be interpreted as a group message.
            val challenge = KEY_CHECK_DOMAIN.encodeToByteArray()
            val signature = private.signatureGenerator(SHA256, ECDSA.SignatureFormat.DER).generateSignatureBlocking(challenge)
            public.signatureVerifier(SHA256, ECDSA.SignatureFormat.DER).tryVerifySignatureBlocking(challenge, signature)
        }.getOrDefault(false)
    }

    /** Signs ciphertext and context, or returns null for malformed inputs. */
    public fun sign(context: GroupMessageSignatureContext, ciphertext: String, nonce: String, privateKey: String): String? {
        val data = signedBytes(context, ciphertext, nonce) ?: return null
        if (privateKey.isBlank() || privateKey.length > MAX_KEY_CHARS) return null
        return runCatching {
            val key = ecdsa.privateKeyDecoder(EC.Curve.P256)
                .decodeFromByteArrayBlocking(EC.PrivateKey.Format.DER, Bytes.decode(privateKey))
            val signature = key.signatureGenerator(SHA256, ECDSA.SignatureFormat.DER).generateSignatureBlocking(data)
            Bytes.encode(signature)
        }.getOrNull()
    }

    /** Verifies using the independently authenticated signing key for this sender and epoch. */
    public fun verify(context: GroupMessageSignatureContext, ciphertext: String, nonce: String, signature: String, publicKey: String): Boolean {
        val data = signedBytes(context, ciphertext, nonce) ?: return false
        if (signature.isBlank() || signature.length > MAX_SIGNATURE_CHARS || publicKey.isBlank() || publicKey.length > MAX_KEY_CHARS) return false
        val encodedSignature = runCatching { Bytes.decode(signature) }.getOrNull() ?: return false
        if (!P256EcdsaDerSignature.hasCanonicalStructure(encodedSignature)) return false
        return runCatching {
            val key = ecdsa.publicKeyDecoder(EC.Curve.P256)
                .decodeFromByteArrayBlocking(EC.PublicKey.Format.DER, Bytes.decode(publicKey))
            key.signatureVerifier(SHA256, ECDSA.SignatureFormat.DER)
                .tryVerifySignatureBlocking(data, encodedSignature)
        }.getOrDefault(false)
    }

    private fun signedBytes(context: GroupMessageSignatureContext, ciphertext: String, nonce: String): ByteArray? {
        if (context.epoch <= 0 || ciphertext.isBlank() || ciphertext.length > MAX_CIPHERTEXT_CHARS || nonce.isBlank() || nonce.length > MAX_NONCE_CHARS) return null
        val ids = listOf(context.groupId, context.senderId, context.clientId)
        if (ids.any { it.isBlank() || it.length > MAX_ID_CHARS }) return null
        val fields = listOf(DOMAIN, context.groupId, context.epoch.toString(), context.senderId, context.clientId, ciphertext, nonce)
            .map { it.encodeToByteArray() }
        // Each field has an unsigned 16-bit prefix: reject before framing, never truncate lengths.
        if (fields.any { it.size > 65535 }) return null
        return Bytes.concat(*fields.map { Bytes.lengthPrefixed(it) }.toTypedArray())
    }

    private companion object {
        const val DOMAIN = "MetoChat group message signature v1"
        const val KEY_CHECK_DOMAIN = "MetoChat group signing key validation v1"
        const val MAX_ID_CHARS = 128
        const val MAX_CIPHERTEXT_CHARS = 65535
        const val MAX_NONCE_CHARS = 256
        const val MAX_KEY_CHARS = 2048
        const val MAX_SIGNATURE_CHARS = 256
    }
}
