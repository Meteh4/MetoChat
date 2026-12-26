@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import kotlinx.coroutines.flow.Flow

/**
 * The platform side of OS push: the target this installation can be reached at, the permission the
 * user gave, and the request that makes the platform hand the target over.
 *
 * Implemented per platform in `core:data`: Android through Firebase Cloud Messaging (Firebase
 * Installation ID), iOS through Apple Push Notification service behind a Swift bridge, desktop as a
 * plain "no push here". Asking the *user* for the permission is the UI's job (`AppPermission.
 * Notifications`), because only a screen may open a system prompt.
 */
public interface PushMessaging {

    /**
     * `true` when this build has an OS **push** channel. Desktop has none: it announces through its
     * own surfaces instead — the in-app banner while its window is focused and a native notification
     * while it is not (ADR 0042).
     */
    public val isSupported: Boolean

    /** Where an installation of this platform receives its pushes. */
    public val platform: PushPlatform

    /** The permission state, refreshed while collected. */
    public fun observePermission(): Flow<PushPermission>

    /**
     * The push target of this installation and every change of it: the Firebase Installation ID on
     * Android, the APNs device token on iOS, `null` while the platform has not delivered one (or on
     * desktop). Emits the cached value immediately, so callers never wait for the platform.
     */
    public fun observeTarget(): Flow<String?>

    /** Re-reads the permission and (re)asks the platform for a target. Safe to call repeatedly. */
    public suspend fun requestRegistration()
}
