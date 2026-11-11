@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * The wrapping-key provider of a platform whose vault is not written yet (P01-004 is the iOS Keychain; the desktop target has no story at all).
 *
 * It answers **`Unavailable`**, and it does so without pretending: no key is created, nothing is sealed, and every attempt reports the one true thing. The vault on
 * top of it refuses writes instead of falling back to plaintext (ADR 0066 §4), and a class migration against it fails while leaving the legacy record where it is —
 * which is exactly what `SecretClassMigration` is built to do.
 *
 * A platform that ships this provider is a platform where E2EE **cannot** be provisioned, so the alternative to this class is not "working E2EE", it is an exception
 * thrown from a DI graph at startup.
 */
internal object UnprovisionedWrappingKeyProvider : WrappingKeyProvider {

    override fun usability(): VaultState = VaultState.Unavailable

    override fun wrap(plaintext: ByteArray): WrappingResult = WrappingResult.Failed(VaultState.Unavailable)

    override fun unwrap(wrapped: ByteArray): WrappingResult = WrappingResult.Failed(VaultState.Unavailable)
}
