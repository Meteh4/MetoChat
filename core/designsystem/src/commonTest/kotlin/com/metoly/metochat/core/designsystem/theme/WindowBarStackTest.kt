@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowBarStackTest {

    @Test
    fun `nested dark surface restores outer light bars when outer theme stayed light`() {
        val stack = WindowBarStack()
        val rootToken = Any()
        val viewerToken = Any()

        assertFalse(stack.set(rootToken, darkTheme = false))
        assertTrue(stack.set(viewerToken, darkTheme = true))
        assertEquals(false, stack.remove(viewerToken))
        assertNull(stack.remove(rootToken))
        assertTrue(stack.isEmpty)
    }

    @Test
    fun `outer theme flipping to dark while nested viewer is open stays dark when viewer closes`() {
        val stack = WindowBarStack()
        val rootToken = Any()
        val viewerToken = Any()

        // 1. App starts in Light mode; user opens full-screen dark media viewer.
        assertFalse(stack.set(rootToken, darkTheme = false))
        assertTrue(stack.set(viewerToken, darkTheme = true))

        // 2. While viewing media, OS Dark Mode turns on underneath; top layer stays dark.
        assertTrue(stack.set(rootToken, darkTheme = true))

        // 3. Closing the media viewer resolves to the updated outer Dark theme, never stale Light.
        assertEquals(true, stack.remove(viewerToken))
    }
    @Test
    fun `nested overrides update in place and reveal the latest remaining owner`() {
        val stack = WindowBarStack()
        val viewer = Any()
        val dialog = Any()
        assertNull(stack.current)
        stack.set(viewer, true)
        stack.set(dialog, false)
        assertFalse(stack.current!!)
        stack.set(viewer, false)
        stack.set(viewer, true)
        assertFalse(stack.current!!)
        stack.remove(dialog)
        assertTrue(stack.current!!)
        stack.remove(viewer)
        assertNull(stack.current)
    }
}
