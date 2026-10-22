@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Which surface one announcement takes on Desktop (ADR 0042, R-NOTIF-1).
 *
 * The rule is deliberately a pure function: the shell only adds "is this a desktop at all", and
 * nothing about the decision needs a window, a composition or an operating system to be verified.
 */
class NotificationSurfaceTest {

    @Test
    fun anAnnouncementForAWindowInFrontIsTheInAppBanner() {
        assertEquals(NotificationSurface.Banner, notificationSurfaceOf(isAppFocused = true))
    }

    @Test
    fun anAnnouncementForAWindowBehindOthersIsTheNativeNotification() {
        assertEquals(NotificationSurface.NativeNotification, notificationSurfaceOf(isAppFocused = false))
    }

    @Test
    fun theTwoSurfacesAreNeverChosenTogether() {
        // One message, one surface: the function has exactly one answer for every state.
        val surfaces = listOf(true, false).map(::notificationSurfaceOf)
        assertEquals(surfaces.toSet().size, surfaces.size)
    }
}
