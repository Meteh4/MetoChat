@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The slider's motion is one fraction — 0 at the range's start, 1 at its end — so the mappings
 * between it and the caller's value, the thumb's place on the track and the finger's place over it
 * are pure and clamped, and can be reasoned about without rendering or a pointer (R-COMP-39).
 */
class MetoSliderTest {

    @Test
    fun `a value maps onto the fraction of its range and back`() {
        val range = 2f..40f
        assertEquals(0f, fractionOf(2f, range))
        assertEquals(1f, fractionOf(40f, range))
        assertEquals(0.5f, fractionOf(21f, range))
        assertEquals(21f, valueOf(0.5f, range))
        assertEquals(2f, valueOf(0f, range))
        assertEquals(40f, valueOf(1f, range))
    }

    @Test
    fun `a value outside its range shows at the nearer end`() {
        val range = 0f..1000f
        assertEquals(0f, fractionOf(-5f, range))
        assertEquals(1f, fractionOf(1500f, range))
        assertEquals(0f, valueOf(-1f, range))
        assertEquals(1000f, valueOf(2f, range))
    }

    @Test
    fun `an empty range rests at its start`() {
        assertEquals(0f, fractionOf(3f, 3f..3f))
        assertEquals(3f, valueOf(0.7f, 3f..3f))
    }

    @Test
    fun `the thumb's spring is the scheme's, settling to a ten-thousandth of the track`() {
        val scheme = spring<Float>(dampingRatio = 0.8f, stiffness = 380f)
        val thumb = thumbSpring(scheme) as SpringSpec<Float>
        assertEquals(0.8f, thumb.dampingRatio)
        assertEquals(380f, thumb.stiffness)
        val threshold = checkNotNull(thumb.visibilityThreshold)
        assertEquals(THUMB_SETTLE_THRESHOLD, threshold)
        assertTrue(threshold < 0.001f, "a playing video's tick must be well above the threshold")
        // A scheme that is not a spring is used as it is.
        val other = tween<Float>()
        assertEquals(other, thumbSpring(other))
    }

    @Test
    fun `the thumb rests inside the end caps and never leaves the pill`() {
        // A 16px track: a 16px by 23.2px thumb, its end on the track's end at either end of the range.
        val inset = thumbInset(trackHeight = 16f, thumbHeight = 16f)
        assertEquals(11.6f, inset, 0.001f)
        assertEquals(inset, thumbCenterX(0f, width = 300f, inset = inset, mirrored = false), 0.001f)
        assertEquals(300f - inset, thumbCenterX(1f, width = 300f, inset = inset, mirrored = false), 0.001f)
        assertEquals(150f, thumbCenterX(0.5f, width = 300f, inset = inset, mirrored = false), 0.001f)
        assertEquals(300f - inset, thumbCenterX(-1f, width = 300f, inset = inset, mirrored = true), 0.001f)
    }

    @Test
    fun `the thumb's end cap is concentric with the track's at either end of the range`() {
        val height = 16f
        val thumb = thumbSizeFor(thumbHeight = height)
        assertEquals(height * THUMB_ASPECT, thumb.width, 0.001f)
        assertEquals(height, thumb.height, 0.001f)
        val inset = thumbInset(trackHeight = height, thumbHeight = thumb.height)
        val center = thumbCenterX(0f, width = 300f, inset = inset, mirrored = false)
        assertEquals(height / 2f, center - (thumb.width - thumb.height) / 2f, 0.001f)
        // The margin around the thumb's end is the one above and below it: none, the thumb is as tall
        // as the track, so its end lies on the track's end.
        assertEquals(0f, center - thumb.width / 2f, 0.001f)
        // A shorter thumb keeps the ring's width around its end too.
        val short = thumbInset(trackHeight = height, thumbHeight = 12f)
        val shortCenter = thumbCenterX(0f, width = 300f, inset = short, mirrored = false)
        assertEquals(2f, shortCenter - 12f * THUMB_ASPECT / 2f, 0.001f)
    }

    @Test
    fun `right to left the range starts at the right`() {
        val inset = thumbInset(trackHeight = 16f, thumbHeight = 16f)
        assertEquals(300f - inset, thumbCenterX(0f, width = 300f, inset = inset, mirrored = true), 0.001f)
        assertEquals(inset, thumbCenterX(1f, width = 300f, inset = inset, mirrored = true), 0.001f)
    }

    @Test
    fun `the finger's place is the inverse of the thumb's`() {
        val inset = thumbInset(trackHeight = 16f, thumbHeight = 16f)
        listOf(0f, 0.2f, 0.5f, 0.9f, 1f).forEach { fraction ->
            listOf(false, true).forEach { mirrored ->
                val x = thumbCenterX(fraction, width = 300f, inset = inset, mirrored = mirrored)
                assertEquals(fraction, fractionAt(x, width = 300f, inset = inset, mirrored = mirrored), 0.0001f)
            }
        }
    }

    @Test
    fun `a finger past the caps is clamped and a track without travel rests at the start`() {
        val inset = thumbInset(trackHeight = 16f, thumbHeight = 16f)
        assertEquals(0f, fractionAt(-40f, width = 300f, inset = inset, mirrored = false))
        assertEquals(1f, fractionAt(340f, width = 300f, inset = inset, mirrored = false))
        assertEquals(0f, fractionAt(5f, width = 20f, inset = inset, mirrored = false))
    }

    @Test
    fun `the light is out at the start and comes on over the first stretch of travel`() {
        assertEquals(0f, beamAlpha(0f))
        assertTrue(beamAlpha(0.01f) in 0f..1f)
        assertTrue(beamAlpha(0.02f) > beamAlpha(0.01f), "the light must come on gradually")
        assertEquals(1f, beamAlpha(0.5f))
        assertEquals(1f, beamAlpha(1f))
    }

    @Test
    fun `only the ends of the range are ends`() {
        assertTrue(isAtEnd(0f))
        assertTrue(isAtEnd(1f))
        assertFalse(isAtEnd(0.5f))
        assertFalse(isAtEnd(0.999f))
    }

    @Test
    fun `the arrows step along the track and swap right to left`() {
        assertEquals(0.51f, keyboardTarget(Key.DirectionRight, 0.5f, mirrored = false)!!, 0.0001f)
        assertEquals(0.49f, keyboardTarget(Key.DirectionLeft, 0.5f, mirrored = false)!!, 0.0001f)
        assertEquals(0.49f, keyboardTarget(Key.DirectionRight, 0.5f, mirrored = true)!!, 0.0001f)
        assertEquals(0.51f, keyboardTarget(Key.DirectionLeft, 0.5f, mirrored = true)!!, 0.0001f)
        assertEquals(0.51f, keyboardTarget(Key.DirectionUp, 0.5f, mirrored = true)!!, 0.0001f)
        assertEquals(0.49f, keyboardTarget(Key.DirectionDown, 0.5f, mirrored = true)!!, 0.0001f)
    }

    @Test
    fun `the page keys step a tenth and home and end go to the ends`() {
        assertEquals(0.6f, keyboardTarget(Key.PageUp, 0.5f, mirrored = false)!!, 0.0001f)
        assertEquals(0.4f, keyboardTarget(Key.PageDown, 0.5f, mirrored = false)!!, 0.0001f)
        assertEquals(0f, keyboardTarget(Key.MoveHome, 0.5f, mirrored = false))
        assertEquals(1f, keyboardTarget(Key.MoveEnd, 0.5f, mirrored = false))
    }

    @Test
    fun `a key never leaves the range and other keys pass on`() {
        assertEquals(1f, keyboardTarget(Key.DirectionRight, 1f, mirrored = false))
        assertEquals(0f, keyboardTarget(Key.PageDown, 0.05f, mirrored = false))
        assertNull(keyboardTarget(Key.Enter, 0.5f, mirrored = false))
        assertNull(keyboardTarget(Key.Spacebar, 0.5f, mirrored = false))
    }

    @Test
    fun `the ring is drawn outside the track so it never narrows the component`() {
        val trackSize = Size(width = 300f, height = 16f)
        val borderWidth = 2f
        val topLeft = outsetBorderTopLeft(borderWidth)
        val borderSize = outsetBorderSize(trackSize, borderWidth)
        val corner = outsetBorderCornerRadius(trackSize.height / 2f, borderWidth)

        // A stroke centered on topLeft to borderSize extends half its width inward and half outward:
        // its inner edge lies at (0, 0) to (300, 16) and its outer edge at (-2, -2) to (302, 18).
        assertEquals(-1f, topLeft.x, 0.001f)
        assertEquals(-1f, topLeft.y, 0.001f)
        assertEquals(302f, borderSize.width, 0.001f)
        assertEquals(18f, borderSize.height, 0.001f)
        assertEquals(9f, corner.x, 0.001f)
        assertEquals(0f, topLeft.y + borderWidth / 2f, 0.001f)
        assertEquals(trackSize.height, topLeft.y + borderSize.height - borderWidth / 2f, 0.001f)
    }
}
