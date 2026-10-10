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
)
