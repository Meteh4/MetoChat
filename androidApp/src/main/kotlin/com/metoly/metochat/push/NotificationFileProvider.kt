@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import androidx.core.content.FileProvider

/**
 * Hands the pictures of message notifications to the notification panel (ADR 0023). The files are
 * in `cacheDir/notifications/` (`res/xml/notification_paths.xml`); the system is granted read
 * access to each URI by the notification that carries it (`MessagingStyle.Message.setData`).
 *
 * An own subclass with an own authority (`<applicationId>.notifications`), because FileKit already
 * registers the plain `FileProvider` under its authority and two entries of one class would merge.
 */
class NotificationFileProvider : FileProvider() {

    companion object {
        /** The authority declared in the manifest. */
        fun authority(context: Context): String = "${context.packageName}.notifications"
    }
}
