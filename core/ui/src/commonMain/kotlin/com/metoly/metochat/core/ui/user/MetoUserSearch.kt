@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.user

import com.metoly.metochat.core.model.user.UserProfile

/**
 * The client side of a user (friend) search, shared by every place that searches people: the
 * new-chat sheet, the group dialogs and the profile pickers.
 *
 * The search itself belongs to the server (R-PAGE-8): the device only stores the pages it has
 * shown, so filtering what is stored would silently miss everyone who was never loaded. These
 * helpers are what remains on the device:
 *
 * - [normalize] turns what was typed into the term that is sent (the same `@`-tolerance the server
 *   applies, so both sides search the same thing);
 * - [matches] reproduces the server's matching for the friends that *are* stored, so a screen can
 *   still answer with what the device knows while the server cannot be reached (§8.8, offline
 *   first).
 *
 * [DEBOUNCE_MILLIS] is how long typing pauses before a request goes out: the text field holds the
 * keystrokes, the data layer hears one query per pause (R-PERF-10).
 */
public object MetoUserSearch {

    /** Typing pause after which the query reaches the ViewModel and from there the server. */
    public const val DEBOUNCE_MILLIS: Long = 300

    /** The server clamps the term the same way, and a 64-character name is already generous. */
    private const val MAX_QUERY_LENGTH: Int = 64

    /**
     * The term to search for: trimmed, without the leading `@`, and never longer than the server
     * reads. Blank when there is nothing to search for — an empty search box is not a query, it is
     * the list itself.
     */
    public fun normalize(query: String): String =
        query.trim().removePrefix("@").trim().take(MAX_QUERY_LENGTH)

    /**
     * Whether [profile] answers an already normalized [normalizedQuery]: the username or the display
     * name contains it, case-insensitively — the same fields and the same way as the server's
     * `get_friends` (R-PAGE-8).
     */
    public fun matches(profile: UserProfile, normalizedQuery: String): Boolean {
        if (normalizedQuery.isEmpty()) return true
        return profile.username.contains(normalizedQuery, ignoreCase = true) ||
            profile.displayName?.contains(normalizedQuery, ignoreCase = true) == true
    }

    /** The stored friends that match, in the order they were given. */
    public fun filter(profiles: List<UserProfile>, query: String): List<UserProfile> {
        val normalized = normalize(query)
        if (normalized.isEmpty()) return profiles
        return profiles.filter { matches(it, normalized) }
    }
}
