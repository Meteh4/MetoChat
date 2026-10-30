@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

class ThemeTransitionTest {

    @Test
    fun `maxRevealRadius measures exact distance to furthest viewport corner`() {
        val bounds = Rect(left = 0f, top = 0f, right = 300f, bottom = 400f)

        // Origin at top-left (0, 0) -> furthest corner is bottom-right (300, 400) -> 3-4-5 = 500f.
        assertEquals(500f, maxRevealRadius(Offset.Zero, bounds), absoluteTolerance = 0.001f)

        // Origin near bottom-right radio button (260, 340) -> furthest corner is top-left (0, 0).
        val fromRadio = maxRevealRadius(Offset(260f, 340f), bounds)
        assertTrue(abs(fromRadio - 428.0187f) < 0.01f)
    }

    @Test
    fun `screen-to-plane offset subtraction aligns wave circle across separate OS windows`() {
        val rootWindowOrigin = Offset(0f, 0f)
        val sheetWindowOrigin = Offset(0f, 920f)
        val tapOnScreen = Offset(940f, 1420f)
        val seamPointOnScreen = Offset(540f, 920f)

        val localCenterInRoot = tapOnScreen - rootWindowOrigin
        val localCenterInSheet = tapOnScreen - sheetWindowOrigin

        val seamInRoot = seamPointOnScreen - rootWindowOrigin
        val seamInSheet = seamPointOnScreen - sheetWindowOrigin

        // At every physical screen pixel along the sheet boundary, both windows compute the exact
        // same radial distance from the user's finger.
        assertEquals(
            (seamInRoot - localCenterInRoot).getDistance(),
            (seamInSheet - localCenterInSheet).getDistance(),
            absoluteTolerance = 0.0001f,
        )
    }

    @Test
    fun `tap origin records once, ignores Unspecified, and expires stale sunset taps`() {
        val clock = TestTimeSource()
        val controller = ThemeTransitionController(timeSource = clock)

        controller.recordTapOrigin(Offset.Unspecified)
        assertNull(controller.consumeTapOrigin())

        val finger = Offset(312f, 784f)
        controller.recordTapOrigin(finger)
        assertEquals(finger, controller.consumeTapOrigin())
        assertNull(controller.consumeTapOrigin())

        // Tapping System while OS matches Light does not transition immediately; a much later
        // automatic sunset switch must fall back to the star origin rather than a stale tap.
        controller.recordTapOrigin(finger)
        clock += 5.seconds
        assertNull(controller.consumeTapOrigin())
    }

    @Test
    fun `barFlipProgressThreshold stays normalized within zero to one`() {
        val bounds = Rect(left = 0f, top = 0f, right = 1080f, bottom = 2400f)
        val origin = Offset(960f, 1800f)
        val maxRadius = maxRevealRadius(origin, bounds)
        val threshold = barFlipProgressThreshold(origin, bounds, maxRadius)

        assertTrue(threshold in 0.25f..0.75f)
        assertEquals(0f, barFlipProgressThreshold(origin, bounds, maxRadius = 0f))
    }

    @Test
    fun `dispatchThemeSelection records origin and invokes commit callback immediately when unattached`() {
        val controller = ThemeTransitionController()
        val tap = Offset(420f, 960f)
        var committed = false

        controller.dispatchThemeSelection(tap) { committed = true }

        assertTrue(committed)
        assertEquals(tap, controller.consumeTapOrigin())
    }

    @Test
    fun `missing compose planes commits selection and preserves tap origin`() {
        if (usesNativeWindowReveal) return
        val controller = ThemeTransitionController().apply {
            hostScope = CoroutineScope(Dispatchers.Unconfined)
        }
        val tap = Offset(420f, 960f)
        var committed = false

        controller.dispatchThemeSelection(tap) { committed = true }

        assertTrue(committed)
        assertTrue(!controller.isPendingCapture)
        assertTrue(!controller.isPreArmedWaitingForCommit)
        assertEquals(tap, controller.consumeTapOrigin())
    }

}
