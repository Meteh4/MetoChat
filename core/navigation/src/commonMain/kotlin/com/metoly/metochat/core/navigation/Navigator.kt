@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.navigation

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey

/**
 * The only object allowed to mutate the back stack (PROJECT_RULES.md §7).
 * Screens never touch [NavBackStack] directly; they call these intent-revealing methods.
 */
public class Navigator(private val backStack: NavBackStack<NavKey>) {

    public val currentKey: NavKey? get() = backStack.lastOrNull()

    /**
     * Whether the step being animated right now is a **hand-over** ([HeroDestination]): the screen
     * that is opening is presented by an element travelling from the screen it covers (a photo out
     * of its bubble, R-MOT-13), so the graph must crossfade instead of sliding the two screens —
     * a slide would move the bubble's own copy of that photo sideways while the same photo is
     * already flying towards the viewer.
     *
     * Remembered as the last step's answer rather than read off the stack: by the time a pop
     * animates, the popped key is already gone from the stack, and a predictive back gesture asks
     * for the spec *before* the pop happens.
     */
    public var isHeroStep: Boolean = false
        private set

    /** Pushes [key]; ignored if it is already on top (protects against double taps). */
    public fun navigate(key: NavKey) {
        if (backStack.lastOrNull() != key) {
            recordStep(from = backStack.lastOrNull(), to = key)
            backStack.add(key)
        }
    }

    /** Replaces the top entry with [key] (e.g. "forgot password" -> "reset password"). */
    public fun replaceCurrent(key: NavKey) {
        recordStep(from = backStack.lastOrNull(), to = key)
        if (backStack.isEmpty()) {
            backStack.add(key)
        } else {
            backStack[backStack.lastIndex] = key
        }
    }

    /** Pops the top entry. Never empties the stack. @return `false` if nothing was popped. */
    public fun goBack(): Boolean {
        if (backStack.size <= 1) return false
        recordStep(from = backStack.lastOrNull(), to = backStack.getOrNull(backStack.lastIndex - 1))
        backStack.removeAt(backStack.lastIndex)
        return true
    }

    /** Pops entries until [key] is on top. @return `false` if [key] is not in the stack. */
    public fun popUpTo(key: NavKey): Boolean {
        val index = backStack.lastIndexOf(key)
        if (index == -1) return false
        recordStep(from = backStack.lastOrNull(), to = key)
        while (backStack.lastIndex > index) backStack.removeAt(backStack.lastIndex)
        return true
    }

    /** Clears the stack and shows [key] as the only entry. The stack is never observed empty. */
    public fun replaceAll(key: NavKey) {
        replaceAll(listOf(key))
    }

    /**
     * Replaces the whole stack with [keys] (last one on top), e.g. the synthetic stack of a deep
     * link (R-NAV-13): tapping a notification opens the chat with the app's own back stack behind
     * it. An empty [keys] is ignored: the stack is never observed empty.
     */
    public fun replaceAll(keys: List<NavKey>) {
        if (keys.isEmpty() || backStack.toList() == keys) return
        recordStep(from = backStack.lastOrNull(), to = keys.lastOrNull())
        keys.forEach { key -> backStack.add(key) }
        while (backStack.size > keys.size) backStack.removeAt(0)
    }

    /** Remembers how the step that is about to happen is presented — see [isHeroStep]. */
    private fun recordStep(from: NavKey?, to: NavKey?) {
        isHeroStep = from is HeroDestination || to is HeroDestination
    }
}
