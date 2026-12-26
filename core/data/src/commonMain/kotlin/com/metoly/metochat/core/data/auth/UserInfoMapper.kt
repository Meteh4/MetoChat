@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthUser
import io.github.jan.supabase.auth.user.UserInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** `user_metadata` key written at sign-up. OAuth providers use `full_name` / `name` instead. */
internal const val METADATA_DISPLAY_NAME = "display_name"

internal fun UserInfo.toAuthUser(): AuthUser = AuthUser(
    id = id,
    email = email,
    displayName = userMetadata.firstString(METADATA_DISPLAY_NAME, "full_name", "name"),
    avatarUrl = userMetadata.firstString("avatar_url", "picture"),
)

private fun JsonObject?.firstString(vararg keys: String): String? {
    if (this == null) return null
    return keys.firstNotNullOfOrNull { key ->
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
