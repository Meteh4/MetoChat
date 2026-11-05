package com.metoly.metochat.core.data.widget

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.metoly.metochat.core.model.widget.WidgetContract
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM snapshot envelope. The key is generated on this installation in Android Keystore;
 * it is never in Room, a backup, a preference or the snapshot. Swift uses the identical v1
 * prefix, nonce/ciphertext/tag layout and AAD, but a different device-only Keychain key.
 */
public object AndroidWidgetSnapshotProtection {
    private const val KEY_ALIAS = "com.metoly.metochat.widget_snapshot.v1"
    private const val PREFIX = WidgetContract.SNAPSHOT_ENVELOPE_PREFIX
    private const val AAD = WidgetContract.SNAPSHOT_ENVELOPE_AAD
    private const val MAX_BYTES = 1_000_000
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    /** Never returns plaintext as a fallback; a Keystore failure aborts the publish. */
    @Synchronized
    public fun protect(json: String): String {
        val bytes = json.encodeToByteArray()
        require(bytes.size <= MAX_BYTES) { "Widget snapshot is too large" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true) ?: error("Widget Keystore key is unavailable"))
        cipher.updateAAD(AAD.encodeToByteArray())
        val nonce = cipher.iv
        check(nonce.size == NONCE_BYTES) { "Invalid widget nonce" }
        return PREFIX + Base64.encodeToString(nonce + cipher.doFinal(bytes), Base64.NO_WRAP)
    }

    /** Corrupt, legacy plaintext or pre-unlock snapshots fail closed; the widget shows its setup. */
    @Synchronized
    public fun open(envelope: String): String? {
        if (!envelope.startsWith(PREFIX) || envelope.length > MAX_BYTES * 2) return null
        return runCatching {
            val data = Base64.decode(envelope.removePrefix(PREFIX), Base64.NO_WRAP)
            if (data.size < NONCE_BYTES + TAG_BITS / 8 || data.size > MAX_BYTES + NONCE_BYTES + TAG_BITS / 8) {
                return null
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(create = false) ?: return null,
                GCMParameterSpec(TAG_BITS, data.copyOfRange(0, NONCE_BYTES)))
            cipher.updateAAD(AAD.encodeToByteArray())
            cipher.doFinal(data.copyOfRange(NONCE_BYTES, data.size)).decodeToString()
        }.getOrNull()
    }

    /** Invalidates even a stale file from the previous signed-in account. */
    @Synchronized
    public fun forget() {
        keyStore().deleteEntry(KEY_ALIAS)
    }

    private fun key(create: Boolean): SecretKey? {
        val stored = keyStore().getKey(KEY_ALIAS, null) as? SecretKey
        if (stored != null || !create) return stored
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
}
