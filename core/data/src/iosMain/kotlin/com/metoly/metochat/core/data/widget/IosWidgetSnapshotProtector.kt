package com.metoly.metochat.core.data.widget

/** Swift/CryptoKit holds the widget-only Keychain key. The E2EE identity stays in Room and is
 * NEVER exposed to an extension; this port passes only the already authenticated widget JSON.
 */
public interface IosWidgetSnapshotProtector {
    /** Returns a device-encrypted envelope, or null; never returns the plaintext argument. */
    public fun protect(json: String): String?

    /** Delete the widget-only key on sign-out / account switch; false means retry. */
    public fun forget(): Boolean
}
