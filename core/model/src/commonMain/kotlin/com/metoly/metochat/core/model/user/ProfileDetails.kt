@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import kotlinx.serialization.Serializable

/**
 * The identity fields of the signed-in user's own profile, as edited together on the profile
 * screen. Values are already normalized (trimmed names, lower-case username).
 *
 * @property lastName `null` when the user left it empty.
 */
@Serializable
public data class ProfileDetails(
    val firstName: String,
    val lastName: String?,
    val username: String,
) {
    /** The name other users see: "first name last name". */
    val displayName: String
        get() = listOfNotNull(firstName, lastName).joinToString(" ")
}
