@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.security.keystore.UserNotAuthenticatedException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * L1 of ADR 0066 §2 on Android: the wrapping key lives in the **Keystore**, and this class never sees its bytes (P01-003).
 *
 * What makes the key non-exportable is not a promise here — it is the platform: an `AndroidKeyStore` AES key has no encoding, so there is nothing to
 * return even if a caller asked. [WrappingKeyProvider] has no method that returns key material in the first place.
 *
 * **The device is the acceptance, not this file.** StrongBox is requested where the API level and the device allow it, with the documented fallback to
 * the TEE (ADR 0066 §5); whether a given device actually backs the key with secure hardware is an owner check on hardware, and no host test observes it.
 *
 * **User authentication is deliberately not required** on this key (ADR 0066 §5): the same vault must work for background receive while the device is
 * locked, and a key that demanded an unlock would stop message delivery rather than protect it.
 */
internal class AndroidWrappingKeyProvider(
    private val alias: String = DEFAULT_ALIAS,
    private val strongBoxPreferred: Boolean = true,
) : WrappingKeyProvider {

    /**
     * Whether the key can be used right now.
     *
     * A **missing** alias is not a failure: the key is created on first use, so the answer is `null` (usable) and [wrap] provisions it. An alias that
     * exists but cannot be read is [VaultState.Corrupt] and is **never** regenerated — replacing a wrapping key would orphan every secret it wrapped.
     */
    override fun usability(): VaultState? {
        val keyStore = keyStoreOrNull() ?: return VaultState.Unavailable
        if (!keyStore.containsAlias(alias)) return null
        return try {
            if (keyStore.getKey(alias, null) is SecretKey) null else VaultState.Corrupt
        } catch (error: UnrecoverableKeyException) {
            VaultState.Corrupt
        } catch (error: Exception) {
            VaultState.Unavailable
        }
    }

    /** Encrypts [plaintext] under the Keystore key and prepends the IV the platform chose. */
    override fun wrap(plaintext: ByteArray): WrappingResult {
        val key = keyOrNull() ?: return WrappingResult.Failed(VaultState.Unavailable)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            WrappingResult.Bytes(cipher.iv + cipher.doFinal(plaintext))
        } catch (error: KeyPermanentlyInvalidatedException) {
            WrappingResult.Failed(VaultState.Corrupt)
        } catch (error: UserNotAuthenticatedException) {
            WrappingResult.Failed(VaultState.Locked)
        } catch (error: Exception) {
            WrappingResult.Failed(VaultState.Unavailable)
        }
    }

    /** Decrypts [wrapped] (`iv ‖ ciphertext`), and reports a tag that does not verify as [VaultState.Corrupt]. */
    override fun unwrap(wrapped: ByteArray): WrappingResult {
        if (wrapped.size <= IV_BYTES) return WrappingResult.Failed(VaultState.Corrupt)
        val key = keyOrNull() ?: return WrappingResult.Failed(VaultState.Unavailable)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, wrapped, 0, IV_BYTES))
            WrappingResult.Bytes(cipher.doFinal(wrapped, IV_BYTES, wrapped.size - IV_BYTES))
        } catch (error: AEADBadTagException) {
            WrappingResult.Failed(VaultState.Corrupt)
        } catch (error: KeyPermanentlyInvalidatedException) {
            WrappingResult.Failed(VaultState.Corrupt)
        } catch (error: UserNotAuthenticatedException) {
            WrappingResult.Failed(VaultState.Locked)
        } catch (error: Exception) {
            WrappingResult.Failed(VaultState.Unavailable)
        }
    }

    private fun keyStoreOrNull(): KeyStore? = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null, null) }
    } catch (error: Exception) {
        null
    }

    /**
     * The key, **creating it only when the alias holds nothing**. A key that exists but cannot be read is never replaced: a new wrapping key over old
     * ciphertext is a device that silently loses every secret it had.
     */
    private fun keyOrNull(): SecretKey? {
        val keyStore = keyStoreOrNull() ?: return null
        if (keyStore.containsAlias(alias)) {
            return try {
                keyStore.getKey(alias, null) as? SecretKey
            } catch (error: Exception) {
                null
            }
        }
        return try {
            generateKey()
        } catch (error: Exception) {
            null
        }
    }

    private fun generateKey(): SecretKey {
        if (strongBoxPreferred && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generateKey(strongBox = true)
            } catch (error: StrongBoxUnavailableException) {
                // ADR 0066 §5: a documented fallback to the TEE, not a silent one.
            } catch (error: ProviderException) {
                // Some devices report a missing StrongBox as a ProviderException rather than the typed exception.
            }
        }
        return generateKey(strongBox = false)
    }

    private fun generateKey(strongBox: Boolean): SecretKey {
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            // ADR 0066 §5: background receive has to keep working while the device is locked.
            .setUserAuthenticationRequired(false)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(builder.build())
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val IV_BYTES = 12
        const val TAG_BITS = 128

        /** Versioned, so a change of algorithm or size becomes a new key rather than a silent reinterpretation of old ciphertext. */
        const val DEFAULT_ALIAS = "metochat.vault.wrapping.v1"
    }
}
