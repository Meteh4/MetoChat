@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import com.metoly.metochat.core.domain.widget.WidgetReloader

/**
 * WidgetKit is Swift-only: Kotlin/Native cannot import it, so the app injects a tiny bridge from
 * `iOSApp.init` (exactly like `IosPushBridge` for APNs). Swift/CryptoKit protects only the
 * authenticated widget JSON with a widget-only Keychain key; the E2EE private identity never
 * crosses this boundary. The string returned by [protectSnapshot] must be encrypted or null.
 */
public interface IosWidgetBridge {

    /** Asks WidgetKit to rebuild every timeline. Must be safe to call from any thread. */
    public fun reloadTimelines()

    /** Encrypt a signed-in snapshot before Kotlin writes anything into the App Group. */
    public fun protectSnapshot(json: String): String?

    /** Revoke a previous account's widget key. Returns false if Keychain could not delete it. */
    public fun forgetSnapshotKey(): Boolean
}

/** [WidgetReloader] backed by the Swift bridge. */
internal class IosWidgetReloader(private val bridge: IosWidgetBridge) : WidgetReloader {
    override fun reload() = bridge.reloadTimelines()
}
