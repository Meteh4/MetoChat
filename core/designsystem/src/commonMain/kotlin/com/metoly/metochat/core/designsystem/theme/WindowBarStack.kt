@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

/**
 * Tracks active `MetoChatTheme` / modal surface bar-contrast layers attached to a single platform
 * window in mount order.
 *
 * Updating an outer layer in place while an inner dark surface (such as the full-screen media
 * viewer) is open preserves layer order: when the inner layer later disposes, the window resolves
 * cleanly to the outer layer's *current* [darkTheme] rather than restoring a stale boolean captured
 * when the inner layer originally mounted.
 */
internal class WindowBarStack {

    private class Entry(
        val token: Any,
        var darkTheme: Boolean,
    )

    private val entries = mutableListOf<Entry>()

    val isEmpty: Boolean
        get() = entries.isEmpty()

    val current: Boolean?
        get() = entries.lastOrNull()?.darkTheme

    /** Inserts or updates [token] and returns the effective `darkTheme` of the topmost active layer. */
    fun set(token: Any, darkTheme: Boolean): Boolean {
        val existing = entries.firstOrNull { it.token === token }
        if (existing != null) {
            existing.darkTheme = darkTheme
        } else {
            entries += Entry(token = token, darkTheme = darkTheme)
        }
        return entries.last().darkTheme
    }

    /**
     * Removes [token] and returns the effective `darkTheme` of the remaining topmost layer, or
     * `null` when no active layer remains on this window.
     */
    fun remove(token: Any): Boolean? {
        entries.removeAll { it.token === token }
        return entries.lastOrNull()?.darkTheme
    }
}
