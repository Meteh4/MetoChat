@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.friend

import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/**
 * Keyset position in a friend search: the matches strictly after ([sortKey], [userId]).
 *
 * The sort key is the server's (`profile_sort_key`), so a page always continues exactly where the
 * previous one ended, whatever the device has stored (R-PAGE-1, R-PAGE-3).
 */
@Serializable
public data class FriendCursor(
    val sortKey: String,
    val userId: UserId,
)
