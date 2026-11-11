package com.metoly.metochat.core.crypto

/**
 * The answer to "does this device have an identity it can use right now" (P01-012).
 *
 * Three states, not two. `Loaded` and `Refused` are the whole vocabulary on purpose: there is no "created a new one because the old one would not open", because that
 * sentence is how a user loses their history without being told.
 */
public sealed interface IdentityLoad {

    /** The identity, loaded or created on a device that genuinely had none. */
    public class Loaded(public val identity: DeviceIdentity) : IdentityLoad

    /** Something is stored and cannot be used — the caller must not seal, and must not create a replacement. */
    public data class Refused(public val reason: KeyStoreUnreadable) : IdentityLoad
}
