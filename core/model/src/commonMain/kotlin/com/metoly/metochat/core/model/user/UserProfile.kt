package com.metoly.metochat.core.model.user

import kotlinx.serialization.Serializable

/**
 * Public profile of a user.
 *
 * @property username unique lower-case handle, shown as "@username".
 * @property displayName optional full name chosen by the user.
 */
@Serializable
public data class UserProfile(
    val id: UserId,
    val username: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
)
