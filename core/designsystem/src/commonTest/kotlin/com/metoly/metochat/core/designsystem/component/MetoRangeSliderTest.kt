@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure geometry, clamping, window panning, grip hit-testing and keyboard step rules of
 * [MetoRangeSlider] (R-COMP-39).
 */
class MetoRangeSliderTest {

    @Test
    fun `start and end bounds respect the minimum span and report when clamped`() {
        val (clampedStart, boundedStart) = clampRangeStart(wantedStart = 0.72f, currentEnd = 0.8f, minSpan = 0.1f)
        assertEquals(0.7f, clampedStart, 0.0001f)
        assertTrue(boundedStart)

        val (freeStart, freeStartBounded) = clampRangeStart(wantedStart = 0.4f, currentEnd = 0.8f, minSpan = 0.1f)
        assertEquals(0.4f, freeStart, 0.0001f)
        assertFalse(freeStartBounded)

        val (clampedEnd, boundedEnd) = clampRangeEnd(wantedEnd = 0.35f, currentStart = 0.3f, minSpan = 0.1f)
        assertEquals(0.4f, clampedEnd, 0.0001f)
        assertTrue(boundedEnd)
    }

    @Test
    fun `shifting a window preserves its span and stops at the ends of the track`() {
        val (middle, middleBounded) = shiftRangeWindow(wantedStart = 0.25f, span = 0.3f)
        assertEquals(0.25f, middle.start, 0.0001f)
        assertEquals(0.55f, middle.endInclusive, 0.0001f)
        assertFalse(middleBounded)

        val (leftStop, leftBounded) = shiftRangeWindow(wantedStart = -0.2f, span = 0.3f)
        assertEquals(0f, leftStop.start, 0.0001f)
        assertEquals(0.3f, leftStop.endInclusive, 0.0001f)
        assertTrue(leftBounded)

        val (rightStop, rightBounded) = shiftRangeWindow(wantedStart = 0.85f, span = 0.3f)
        assertEquals(0.7f, rightStop.start, 0.0001f)
        assertEquals(1f, rightStop.endInclusive, 0.0001f)
        assertTrue(rightBounded)
    }

    @Test
    fun `strip handles sit outside the kept range edges and mirror right to left`() {
        val geometry = RangeSliderGeometry(
            trackHeightPx = 56f,
            handleWidthPx = 16f,
            cornerRadiusPx = 16f,
            hasTrackContent = true,
            mirrored = false,
        )
        assertEquals(8f, geometry.startHandleCenterX(0f, width = 332f), 0.001f)
        assertEquals(324f, geometry.endHandleCenterX(1f, width = 332f), 0.001f)

        val rtl = RangeSliderGeometry(
            trackHeightPx = 56f,
            handleWidthPx = 16f,
            cornerRadiusPx = 16f,
            hasTrackContent = true,
            mirrored = true,
        )
        assertEquals(324f, rtl.startHandleCenterX(0f, width = 332f), 0.001f)
        assertEquals(8f, rtl.endHandleCenterX(1f, width = 332f), 0.001f)
    }

    @Test
    fun `touch hit-testing distinguishes the start handle, end handle, playhead and cut areas`() {
        val geometry = RangeSliderGeometry(
            trackHeightPx = 56f,
            handleWidthPx = 16f,
            cornerRadiusPx = 16f,
            hasTrackContent = true,
            mirrored = false,
        )
        val width = 332f
        val startX = geometry.startHandleCenterX(0.2f, width)
        val endX = geometry.endHandleCenterX(0.8f, width)
        val middleX = geometry.xOf(0.5f, width)
        val cutX = geometry.xOf(0.05f, width)

        assertEquals(
            MetoRangeActiveThumb.Start,
            pickRangeGrip(startX, width, 0.2f, 0.8f, geometry, hasPlayhead = true),
        )
        assertEquals(
            MetoRangeActiveThumb.End,
            pickRangeGrip(endX, width, 0.2f, 0.8f, geometry, hasPlayhead = true),
        )
        assertEquals(
            MetoRangeActiveThumb.Playhead,
            pickRangeGrip(middleX, width, 0.2f, 0.8f, geometry, hasPlayhead = true),
        )
        assertNull(pickRangeGrip(cutX, width, 0.2f, 0.8f, geometry, hasPlayhead = true))
    }

    @Test
    fun `keyboard steps move the focused handle within its allowed span`() {
        val movedStart = rangeKeyboardTarget(
            key = Key.DirectionRight,
            startFraction = 0.2f,
            endFraction = 0.5f,
            minSpan = 0.1f,
            isStartThumb = true,
            mirrored = false,
        )
        assertEquals(0.21f, movedStart?.start ?: -1f, 0.0001f)
        assertEquals(0.5f, movedStart?.endInclusive ?: -1f, 0.0001f)

        val clampedToMinSpan = rangeKeyboardTarget(
            key = Key.MoveEnd,
            startFraction = 0.2f,
            endFraction = 0.5f,
            minSpan = 0.1f,
            isStartThumb = true,
            mirrored = false,
        )
        assertEquals(0.4f, clampedToMinSpan?.start ?: -1f, 0.0001f)
        assertEquals(0.5f, clampedToMinSpan?.endInclusive ?: -1f, 0.0001f)
    }
}
