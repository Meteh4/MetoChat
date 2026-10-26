@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.widget

/**
 * The on-device contract between the Kotlin app and the native home-screen widgets (ADR 0049).
 *
 * A widget cannot reach Koin, Room or the Supabase session: it runs in a separate process and only
 * reads a small snapshot the app publishes to a shared, app-private location. These constants are
 * shared by the publisher (`core:data`), the Android Glance widgets (`androidApp`) and — mirrored
 * as literals with a cross-reference comment — the iOS WidgetKit extension, so all of them agree
 * on where the snapshot and its avatar images live.
 */
public object WidgetContract {

    /** Directory (under `filesDir` on Android, under the App Group container on iOS) holding widget data. */
    public const val WIDGETS_DIR: String = "metochat_widgets"

    /** Name of the JSON file holding the serialized [WidgetSnapshot]. */
    public const val SNAPSHOT_FILE: String = "snapshot.json"

    /** Sub-directory of [WIDGETS_DIR] holding the downloaded avatar images. */
    public const val AVATARS_DIR: String = "avatars"

    /** App Group read by the iOS widgets; must match the app and widget entitlements. */
    public const val APP_GROUP_ID: String = "group.com.metoly.metochat"

    /**
     * Android broadcast action that asks both Glance widgets to redraw. Sent by the publisher after
     * it wrote a new snapshot; handled by `androidApp/widget/WidgetRefreshReceiver`.
     */
    public const val REFRESH_ACTION: String = "com.metoly.metochat.action.WIDGET_REFRESH"

    /** Query parameter of a chat deep link that carries the message to jump to (ADR 0049 §5). */
    public const val MESSAGE_PARAM: String = "message"

    /** Bound on the number of chats and messages written to a snapshot; a widget cannot show more. */
    public const val MAX_CHATS: Int = 8
    public const val MAX_MESSAGES: Int = 20
}
