@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One toast state may be hosted on several layers at once — a screen and the modal sheet open over
 * it — and only the topmost host shows and plays its toasts (R-COMP-43). The rule is pure and can
 * be checked without composing a host.
 */
class MetoToastStateTest {

    @Test
    fun `a lone host is on top`() {
        val state = MetoToastState()
        val screen = MetoToastHostHandle(layer = 0)
        state.attach(screen)
        assertTrue(state.isTopmost(screen))
    }

    @Test
    fun `the host on the deepest layer shows the toasts and the layer takes them back when it closes`() {
        val state = MetoToastState()
        val screen = MetoToastHostHandle(layer = 0)
        val sheet = MetoToastHostHandle(layer = 1)
        state.attach(screen)
        state.attach(sheet)
        assertTrue(state.isTopmost(sheet))
        assertFalse(state.isTopmost(screen))
        state.detach(sheet)
        assertTrue(state.isTopmost(screen))
    }

    @Test
    fun `a deeper host wins whatever the order it appeared in`() {
        val state = MetoToastState()
        val sheet = MetoToastHostHandle(layer = 1)
        val screen = MetoToastHostHandle(layer = 0)
        state.attach(sheet)
        state.attach(screen)
        assertTrue(state.isTopmost(sheet))
        assertFalse(state.isTopmost(screen))
    }

    @Test
    fun `on one layer the host composed last is on top`() {
        val state = MetoToastState()
        val under = MetoToastHostHandle(layer = 0)
        val over = MetoToastHostHandle(layer = 0)
        state.attach(under)
        state.attach(over)
        assertTrue(state.isTopmost(over))
        assertFalse(state.isTopmost(under))
    }

    @Test
    fun `a host that is not attached is never on top`() {
        val state = MetoToastState()
        assertFalse(state.isTopmost(MetoToastHostHandle(layer = 0)))
    }
}
