@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * What the app may tell the user about the vault, as one value the UI and the repositories share (P01-008, ADR 0066 §4).
 *
 * Deliberately **not** text: the strings belong to the resource files, and a token here cannot drift from them or smuggle a claim into one.
 */
internal enum class VaultAvailability {

    /** The master key is present and readable. */
    Ready,

    /** Present but not readable until the device or the user unlocks it. Normal and recoverable — explain, do not regenerate. */
    Locked,

    /** No usable vault root: never provisioned on this device, or destroyed. */
    Unavailable,

    /** The stored value did not authenticate. */
    Corrupt,

    /** There is no signed-in owner, so there is no namespace to be ready or not. */
    NoOwner,

    /** A signed-in owner, a usable vault, and **no master key yet**: the one state in which creating one is legitimate. */
    NotProvisioned,
}

/**
 * Decides what an unavailable vault means for identity, once, in a place both the UI and the repositories can ask (P01-008).
 *
 * The acceptance is a single sentence with two prohibitions — *unavailable keys do not trigger plaintext storage or silent identity
 * regeneration* — and both are only enforce afterwards if one question has one answer. [mayCreateIdentity] is that answer:
 *
 * - **`true` only** for [VaultAvailability.NotProvisioned]: a signed-in owner, a usable vault, nothing stored.
 * - **`false` for every failure**, including [VaultAvailability.NoOwner]. A [VaultAvailability.Locked] vault that "looks empty" must never be read as
 *   "first run": that is precisely how a locked phone becomes a new identity and every previous message becomes unreadable.
 *
 * There is no path here that writes anything: this decides, it does not repair.
 */
internal class VaultAccessPolicy(
    private val vault: ProtectedSecretVault,
    private val namespace: suspend () -> VaultNamespace?,
) {

    /** The one state the UI renders and the repositories branch on. */
    suspend fun availability(): VaultAvailability {
        if (namespace() == null) return VaultAvailability.NoOwner
        return when (val masterKey = vault.read(RECORD_MASTER_KEY_NAME)) {
            is ProtectedSecretRead.Available -> VaultAvailability.Ready
            ProtectedSecretRead.Absent -> VaultAvailability.NotProvisioned
            is ProtectedSecretRead.Failed -> when (masterKey.state) {
                VaultState.Locked -> VaultAvailability.Locked
                VaultState.Unavailable -> VaultAvailability.Unavailable
                VaultState.Corrupt -> VaultAvailability.Corrupt
                VaultState.OwnerMismatch -> VaultAvailability.NoOwner
            }
        }
    }

    /**
     * Whether an identity may be created right now.
     *
     * `true` in exactly one state — see the class comment — and the callers that ask are expected to be the ones that generate one, so
     * "may I" and "do it" cannot drift apart.
     */
    suspend fun mayCreateIdentity(): Boolean = availability() == VaultAvailability.NotProvisioned
}
