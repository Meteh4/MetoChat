@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import com.metoly.metochat.core.model.notification.PushPlatform
import kotlin.test.Test
import kotlin.test.assertEquals

/** The OS suppresses foreground mobile alerts, so the app must show the banner instead. */
class NotificationSurfaceTest {

    @Test
    fun aFocusedDesktopShowsTheInAppBanner() {
        assertEquals(NotificationSurface.Banner, notificationSurfaceOf(PushPlatform.Desktop, isAppFocused = true))
    }

    @Test
    fun aDesktopBehindOtherWindowsShowsTheNativeNotification() {
        assertEquals(
            NotificationSurface.NativeNotification,
            notificationSurfaceOf(PushPlatform.Desktop, isAppFocused = false),
        )
    }

    @Test
    fun anOnScreenAndroidOrIosAppShowsTheBannerInsteadOfDroppingTheAnnouncement() {
        for (platform in listOf(PushPlatform.Android, PushPlatform.Ios)) {
            assertEquals(NotificationSurface.Banner, notificationSurfaceOf(platform, isAppFocused = true))
        }
    }

    @Test
    fun onlyDesktopCanSendAnAnnouncementToTheNativeDesktopNotificationArea() {
        for (platform in PushPlatform.entries) {
            val surface = notificationSurfaceOf(platform, isAppFocused = false)
            val expected = if (platform == PushPlatform.Desktop) {
                NotificationSurface.NativeNotification
            } else {
                NotificationSurface.Banner
            }
            assertEquals(expected, surface)
        }
    }
}
