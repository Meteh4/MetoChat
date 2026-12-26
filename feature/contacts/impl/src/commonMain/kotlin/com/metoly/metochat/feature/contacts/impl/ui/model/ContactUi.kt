@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * A user as rendered in the contacts sheets.
 *
 * @property nickname the handle including the "@" prefix.
 */
@Immutable
@Serializable
internal data class ContactUi(
    val id: String,
    val nickname: String,
    val fullName: String?,
    val avatarUrl: String?,
) {
    /** The line a person tile is titled with: the name, or the handle when no name is set. */
    val displayName: String
        get() = fullName ?: nickname

    /** The quieter second line under [displayName]: the handle, unless it is the title already. */
    val handle: String?
        get() = nickname.takeIf { fullName != null }
}
