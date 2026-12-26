@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import kotlinx.serialization.Serializable

/**
 * Public profile of a user.
 *
 * @property username unique lower-case handle, shown as "@username".
 * @property displayName optional full name shown next to the handle; once the user has entered
 *   a first name it is kept equal to "first name last name" by the server.
 * @property firstName the given name the user entered, `null` until they edit their profile
 *   (accounts created before profile editing only have a [displayName]).
 * @property lastName the family name the user entered; optional even after editing.
 * @property bio a short text the user wrote about themselves (at most [MAX_BIO_LENGTH] characters).
 */
@Serializable
public data class UserProfile(
    val id: UserId,
    val username: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val bio: String? = null,
) {
    public companion object {
        /** Mirrors the database check on `profiles.bio`. */
        public const val MAX_BIO_LENGTH: Int = 140
    }
}
