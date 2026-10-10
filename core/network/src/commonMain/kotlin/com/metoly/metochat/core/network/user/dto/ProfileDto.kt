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
) {
    internal companion object {
        val COLUMNS: Array<String> = arrayOf("id", "username", "display_name", "avatar_url")
    }
}
