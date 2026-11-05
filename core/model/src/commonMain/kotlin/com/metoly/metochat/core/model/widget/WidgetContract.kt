@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.widget

/**
 * The on-device contract between the Kotlin app and the native home-screen widgets (ADR 0049).
 *
 * A widget cannot reach Koin, Room or the Supabase session: it runs in a separate process and only
 * reads a small device-encrypted snapshot the app publishes to a shared, app-private location.
 * The widget-only key lives in Android Keystore or shared iOS Keychain (never in this directory). These constants are
 * shared by the publisher (`core:data`), the deep-link builders (`core:ui`, `:shared`), the Android
 * Glance widgets (`androidApp`) and — mirrored as literals with a cross-reference comment — the iOS
 * WidgetKit extension, so all of them agree on URLs, file names and limits.
 */
public object WidgetContract {

    /** Directory (under `filesDir` on Android, under the App Group container on iOS) holding widget data. */
    public const val WIDGETS_DIR: String = "metochat_widgets"

    /** Signed-in: AES-GCM envelope; signed-out: empty JSON marker. Never clear signed-in JSON. */
    public const val SNAPSHOT_FILE: String = "snapshot.json"

    /** AES-GCM envelope mirrored by the app and WidgetKit; not valid JSON when signed in. */
    public const val SNAPSHOT_ENVELOPE_PREFIX: String = "mcw1:"
    public const val SNAPSHOT_ENVELOPE_AAD: String = "MetoChat widget snapshot v1"

    /** Sub-directory of [WIDGETS_DIR] holding the downloaded avatar images (Base64 text files). */
    public const val AVATARS_DIR: String = "avatars"

    /** App Group read by the iOS widgets; must match the app and widget entitlements. */
    public const val APP_GROUP_ID: String = "group.com.metoly.metochat.Metochat"

    /**
     * Android broadcast action that asks both Glance widgets to redraw. Sent by
     * `AndroidWidgetReloader` after the snapshot changed. Must match the manifest intent-filter.
     */
    public const val REFRESH_ACTION: String = "com.metoly.metochat.action.WIDGET_REFRESH"

    /** Fully-qualified class name of the Android refresh receiver (explicit broadcast, R8-safe). */
    public const val REFRESH_RECEIVER: String = "com.metoly.metochat.widget.WidgetRefreshReceiver"

    // --- Deep links: the single home of the chat URL shape (ADR 0049 §5) ---
    public const val SCHEME: String = "metochat"
    public const val CHAT_HOST: String = "chat"
    public const val CHAT_DEEP_LINK_PREFIX: String = "metochat://chat/"
    public const val MESSAGE_PARAM: String = "message"

    // --- Limits ---
    /** Rows of the "Chats" widget (it only draws the first few that fit its height). */
    public const val MAX_CHATS: Int = 8

    /** Messages written to a snapshot. Enough for a per-chat scope without a huge file. */
    public const val MAX_MESSAGES: Int = 40

    /** Newest messages kept from any one conversation so a busy chat cannot starve the others. */
    public const val PER_CHAT_CAP: Int = 3

    /** How many extra candidates are read from Room before the per-chat balance is applied. */
    public const val MESSAGE_OVERFETCH: Int = 4

    /** Hard cap on a downloaded avatar, in bytes. */
    public const val MAX_AVATAR_BYTES: Int = 512 * 1024
}
