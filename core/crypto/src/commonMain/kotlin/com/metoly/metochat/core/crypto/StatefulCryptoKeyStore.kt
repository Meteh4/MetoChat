package com.metoly.metochat.core.crypto

/**
 * Why a stored value could not be read, in the two ways that are not "there is nothing there".
 *
 * A `null` from [CryptoKeyStore.read] mixes these with [KeyStoreRead.Absent], and for an identity key that mixture is destructive: `CryptoPlatform` reads `null`
 * as "no identity yet" and creates one, which on a locked device would replace the key that seals the user's history. The distinction belongs to the interface,
 * because only the interface can carry it.
 */
public enum class KeyStoreUnreadable {

    /** Present, but not readable until the device or the user unlocks it. Recoverable — and **not** a reason to create anything. */
    Locked,

    /** Present, but did not authenticate or did not parse. Never a fresh install, and never repaired by overwriting. */
    Corrupt,

    /** No usable store on this device at all: never provisioned here, or destroyed. Also not a licence to create a replacement — the caller decides. */
    Unavailable,
}

/** What a state-aware read found. */
public sealed interface KeyStoreRead {

    /** The stored value. */
    public class Value(public val value: String) : KeyStoreRead

    /** Nothing was ever written under that name. */
    public data object Absent : KeyStoreRead

    /** Something is there and it cannot be read right now — for the reason given. */
    public data class Unreadable(public val reason: KeyStoreUnreadable) : KeyStoreRead
}

/**
 * A key store that can tell "absent" from "unreadable" (P01-012).
 *
 * Optional on purpose: [CryptoKeyStore] is implemented by test doubles and by stores that predate the vault, and requiring this of all of them would have meant
 * changing every caller at once. A store that does not implement it keeps the old behaviour, and the code that must not regenerate an identity asks for this one.
 */
public interface StatefulCryptoKeyStore : CryptoKeyStore {

    /** Reads [name] with the three answers [CryptoKeyStore.read] cannot give. */
    public suspend fun readState(name: String): KeyStoreRead

    /**
     * Stores [value] under [name], or throws: a write that cannot be sealed has nowhere else to go.
     *
     * `CryptoKeyStore.write` returns `Unit`, so a refusal would be silent — and a silent refusal here means the identity the caller just generated exists only in
     * memory, which is indistinguishable from a successful save until the next launch.
     */
    public suspend fun writeState(name: String, value: String)
}
