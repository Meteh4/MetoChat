@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.model.notification.PushPlatform
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The rule that decides whether the app listens for announcements at all (ADR 0013, ADR 0042).
 *
 * The interesting row is the third: Desktop listens while it is in the background **because** it has
 * no OS push channel, and Android/iOS do not, because their push already covers that case.
 */
class NotificationGateTest {

    @Test
    fun aDesktopKeepsListeningWithItsWindowInTheBackground() {
        assertTrue(
            shouldListenForAnnouncements(
                platform = PushPlatform.Desktop,
                userId = "user-me",
                isAppInForeground = false,
                hasSubscribers = true,
            ),
        )
    }

    @Test
    fun aPhoneStopsListeningInTheBackgroundBecausePushCoversIt() {
        for (platform in listOf(PushPlatform.Android, PushPlatform.Ios)) {
            assertFalse(
                shouldListenForAnnouncements(
                    platform = platform,
                    userId = "user-me",
                    isAppInForeground = false,
                    hasSubscribers = true,
                ),
                "$platform must not listen in the background",
            )
        }
    }

    @Test
    fun everyPlatformListensWhileItIsOnScreen() {
        for (platform in PushPlatform.entries) {
            assertTrue(
                shouldListenForAnnouncements(
                    platform = platform,
                    userId = "user-me",
                    isAppInForeground = true,
                    hasSubscribers = true,
                ),
                "$platform must listen while it is on screen",
            )
        }
    }

    @Test
    fun nothingIsFetchedWithoutASessionOrWithoutSomebodyToTell() {
        assertFalse(
            shouldListenForAnnouncements(
                platform = PushPlatform.Desktop,
                userId = null,
                isAppInForeground = true,
                hasSubscribers = true,
            ),
        )
        assertFalse(
            shouldListenForAnnouncements(
                platform = PushPlatform.Desktop,
                userId = "user-me",
                isAppInForeground = true,
                hasSubscribers = false,
            ),
        )
    }
}
