@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.model.notification.PushPlatform

/**
 * Whether the app should be listening for announcements at all, given who is signed in, whether a
 * screen is collecting them and whether the app is in the foreground.
 *
 * It is a pure function of those four inputs so the rule can be read — and tested — on its own: the
 * center itself needs a database, a network and a realtime channel (ADR 0013, ADR 0042).
 *
 * The one platform that announces in the background is Desktop, and only because it has no OS push
 * channel: on Android and iOS the push covers that case, so listening there would spend battery to
 * repeat what the system already delivered.
 */
internal fun shouldListenForAnnouncements(
    platform: PushPlatform,
    userId: String?,
    isAppInForeground: Boolean,
    hasSubscribers: Boolean,
): Boolean {
    if (userId == null) return false
    if (!hasSubscribers) return false
    return platform == PushPlatform.Desktop || isAppInForeground
}
