@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.notification

import kotlinx.serialization.Serializable

/** Where an installation receives its push messages; the value stored with the device row. */
@Serializable
public enum class PushPlatform {
    /** Firebase Cloud Messaging, targeted by the Firebase Installation ID. */
    Android,

    /** Apple Push Notification service, targeted by the device token. */
    Ios,

    /** Desktops have no OS push channel yet: notifications are shown inside the app only. */
    Desktop;

    public val value: String
        get() = when (this) {
            Android -> "android"
            Ios -> "ios"
            Desktop -> "desktop"
        }
}
