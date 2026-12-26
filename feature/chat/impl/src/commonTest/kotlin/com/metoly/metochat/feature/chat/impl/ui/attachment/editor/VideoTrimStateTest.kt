@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import com.metoly.metochat.feature.chat.impl.ui.model.VideoEditsUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoTrimStateTest {

    @Test
    fun opensOnTheStagedTrimAndKnowsWhenNothingChanged() {
        val initial = VideoEditsUi(trimStartMillis = 2_000, trimEndMillis = 6_000)
        val state = VideoTrimState(durationMillis = 10_000, initial)

        assertEquals(2_000, state.startMillis)
        assertEquals(6_000, state.endMillis)
        assertEquals(4_000, state.keptMillis)
        assertFalse(state.hasChanges)
        assertFalse(state.isWhole)
    }

    @Test
    fun handlesNeverComeCloserThanTheLeastSpan() {
        val state = VideoTrimState(durationMillis = 10_000, VideoEditsUi())

        assertFalse(state.moveEnd(0.25f))
        assertEquals(2_500, state.endMillis)
        // The start stops a second before the end and says so (a haptic).
        assertTrue(state.moveStart(0.2f))
        assertEquals(1_500, state.startMillis)
        assertFalse(state.moveStart(0.1f))
        assertEquals(1_000, state.startMillis)
    }

    @Test
    fun aVideoShorterThanTheLeastSpanIsKeptWhole() {
        val state = VideoTrimState(durationMillis = 600, VideoEditsUi())

        assertTrue(state.moveStart(0.5f))
        assertEquals(0, state.startMillis)
        assertTrue(state.moveEnd(0.5f))
        assertEquals(600, state.endMillis)
    }

    @Test
    fun editsHaveNoEndWhenTheVideoIsKeptToItsEnd() {
        val state = VideoTrimState(durationMillis = 10_000, VideoEditsUi(muted = true))
        state.moveStart(0.3f)

        val edits = state.edits(muted = true)

        assertEquals(3_000, edits.trimStartMillis)
        assertNull(edits.trimEndMillis)
        assertTrue(edits.muted)
        assertTrue(state.hasChanges)
        state.reset()
        assertTrue(state.isWhole)
        assertTrue(state.edits(muted = false).isIdentity)
    }

    @Test
    fun panningTheWindowPreservesItsKeptDurationAndClampsAtEnds() {
        val state = VideoTrimState(
            durationMillis = 10_000,
            initial = VideoEditsUi(trimStartMillis = 2_000, trimEndMillis = 5_000),
        )

        assertFalse(state.moveWindowToStart(0.4f))
        assertEquals(4_000, state.startMillis)
        assertEquals(7_000, state.endMillis)
        assertEquals(3_000, state.keptMillis)

        assertTrue(state.moveWindowToStart(0.85f))
        assertEquals(7_000, state.startMillis)
        assertEquals(10_000, state.endMillis)
    }

    @Test
    fun commitUndoAndRedoStepThroughTrimSnapshotsIncludingReset() {
        val state = VideoTrimState(durationMillis = 10_000, VideoEditsUi())
        assertFalse(state.canUndo)
        assertFalse(state.canRedo)

        state.moveRange(0.2f..0.8f)
        state.commit()
        assertTrue(state.canUndo)
        assertEquals(2_000, state.startMillis)
        assertEquals(8_000, state.endMillis)

        state.reset()
        assertTrue(state.isWhole)
        assertTrue(state.canUndo)

        assertTrue(state.undo())
        assertEquals(2_000, state.startMillis)
        assertEquals(8_000, state.endMillis)
        assertTrue(state.canRedo)

        assertTrue(state.undo())
        assertEquals(0, state.startMillis)
        assertEquals(10_000, state.endMillis)
        assertFalse(state.canUndo)

        assertTrue(state.redo())
        assertEquals(2_000, state.startMillis)
        assertEquals(8_000, state.endMillis)
    }
}
