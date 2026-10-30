@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

/** A ciphertext and an independently authenticated signature for one group message. */
public data class EncryptedGroupMessage(val ciphertext: String, val nonce: String, val signature: String)

/**
 * Seals group message bytes using an epoch-specific sender key and an independent signing key.
 * The caller must distribute the encryption key and signing public key in an authenticated
 * envelope, store secrets safely, enforce membership epochs, and never fall back to plaintext.
 * This class does not authenticate member identities or implement a group transport by itself.
 */
public class GroupMessageCipher {
    private val signatures = GroupMessageSignature()

    /** A fresh random sender key. Generate a different key for each sender and epoch. */
    public fun newSenderKey(): ByteArray = CryptoPrimitives.randomBytes(KEY_SIZE)

    /** Authenticated encryption and signature; returns null instead of emitting a partial message. */
    public fun seal(
        context: GroupMessageSignatureContext,
        plaintext: ByteArray,
        senderKey: ByteArray,
        signingPrivateKey: String,
    ): EncryptedGroupMessage? {
        val aad = contextBytes(context) ?: return null
        if (senderKey.size != KEY_SIZE || plaintext.size > MAX_PLAINTEXT_BYTES) return null
        return runCatching {
            val iv = CryptoPrimitives.randomBytes(IV_SIZE)
            val key = CryptoPrimitives.hkdf(senderKey, salt = iv, info = KEY_INFO, sizeBytes = KEY_SIZE)
            val ciphertext = Bytes.encode(CryptoPrimitives.seal(key, iv, plaintext, aad))
            val nonce = Bytes.encode(iv)
            val signature = signatures.sign(context, ciphertext, nonce, signingPrivateKey) ?: return null
            EncryptedGroupMessage(ciphertext, nonce, signature)
        }.getOrNull()
    }

    /** Verify the bound sender signing key before attempting authenticated decryption. */
    public fun open(
        context: GroupMessageSignatureContext,
        sealed: EncryptedGroupMessage,
        senderKey: ByteArray,
        signingPublicKey: String,
    ): ByteArray? {
        val aad = contextBytes(context) ?: return null
        if (senderKey.size != KEY_SIZE || sealed.ciphertext.length > MAX_CIPHERTEXT_CHARS ||
            sealed.nonce.length > MAX_NONCE_CHARS || sealed.signature.length > MAX_SIGNATURE_CHARS ||
            !signatures.verify(context, sealed.ciphertext, sealed.nonce, sealed.signature, signingPublicKey)
        ) return null
        return runCatching {
            val iv = Bytes.decode(sealed.nonce)
            if (iv.size != IV_SIZE) return null
            val ciphertext = Bytes.decode(sealed.ciphertext)
            val key = CryptoPrimitives.hkdf(senderKey, salt = iv, info = KEY_INFO, sizeBytes = KEY_SIZE)
            val plaintext = CryptoPrimitives.open(key, iv, ciphertext, aad)
            if (plaintext.size > MAX_PLAINTEXT_BYTES) return null
            plaintext
        }.getOrNull()
    }

    private fun contextBytes(context: GroupMessageSignatureContext): ByteArray? {
        val ids = listOf(context.groupId, context.senderId, context.clientId)
        if (context.epoch <= 0 || ids.any { it.isBlank() || it.length > MAX_ID_CHARS }) return null
        val fields = listOf(AAD_DOMAIN, context.groupId, context.epoch.toString(), context.senderId, context.clientId)
            .map { it.encodeToByteArray() }
        if (fields.any { it.size > 65535 }) return null
        return Bytes.concat(*fields.map { Bytes.lengthPrefixed(it) }.toTypedArray())
    }

    private companion object {
        const val KEY_SIZE = 32
        const val IV_SIZE = 12
        const val MAX_ID_CHARS = 128
        const val MAX_PLAINTEXT_BYTES = 24576
        const val MAX_CIPHERTEXT_CHARS = 65535
        const val MAX_NONCE_CHARS = 256
        const val MAX_SIGNATURE_CHARS = 256
        const val KEY_INFO = "MetoChat E2EE group message v1 key"
        const val AAD_DOMAIN = "MetoChat E2EE group message v1 context"
    }
}
