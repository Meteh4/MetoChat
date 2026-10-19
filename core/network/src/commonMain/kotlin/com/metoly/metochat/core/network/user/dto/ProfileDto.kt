@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Row of `public.profiles` (only the columns the app reads). */
@Serializable
public data class ProfileDto(
    @SerialName("id") val id: String,
    @SerialName("username") val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
    @SerialName("bio") val bio: String? = null,
) {
    internal companion object {
        val COLUMNS: Array<String> = arrayOf("id", "username", "display_name", "avatar_url", "first_name", "last_name", "bio")
    }
}
