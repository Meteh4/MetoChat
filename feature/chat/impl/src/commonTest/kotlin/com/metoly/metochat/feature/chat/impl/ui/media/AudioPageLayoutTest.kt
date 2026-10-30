package com.metoly.metochat.feature.chat.impl.ui.media

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioPageLayoutTest {
    @Test
    fun landscapeUsesSideBySideWhenBothPanesHaveRoom() {
        assertTrue(useWideAudioLayout(796f, 220f, 1f))
        assertTrue(useWideAudioLayout(976f, 600f, 1f))
        assertTrue(useWideAudioLayout(520f, 180f, 1f))
    }

    @Test
    fun portraitSquareAndNarrowSplitWindowsUseTheScrollableStack() {
        assertFalse(useWideAudioLayout(342f, 660f, 1f))
        assertFalse(useWideAudioLayout(720f, 720f, 1f))
        assertFalse(useWideAudioLayout(480f, 200f, 1f))
        assertFalse(useWideAudioLayout(519f, 180f, 1f))
    }

    @Test
    fun largeTextRequiresMoreWidthRatherThanCrushingTheControls() {
        assertFalse(useWideAudioLayout(796f, 220f, 2f))
        assertTrue(useWideAudioLayout(1100f, 600f, 2f))
        assertTrue(useWideAudioLayout(520f, 180f, 0.85f))
    }

    @Test
    fun transientEmptyOrUnboundedConstraintsDoNotSelectTwoColumns() {
        assertFalse(useWideAudioLayout(0f, 0f, 1f))
        assertFalse(useWideAudioLayout(800f, 0f, 1f))
        assertFalse(useWideAudioLayout(Float.POSITIVE_INFINITY, 200f, 1f))
        assertFalse(useWideAudioLayout(800f, 200f, Float.NaN))
    }
}
