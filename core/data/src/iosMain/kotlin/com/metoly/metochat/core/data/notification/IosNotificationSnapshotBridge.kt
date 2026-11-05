@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

/**
 * iOS-only bridge into a Keychain access group shared with the Notification Service Extension.
 * The E2EE identity is NEVER written to an App Group file or shared with WidgetKit. An access
 * control / provisioning failure returns false and prevents rich notifications.
 */
public interface IosNotificationSnapshotBridge {
    public fun publishSnapshot(json: String): Boolean
    public fun forgetSnapshot(): Boolean
}
