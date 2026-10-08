package com.metoly.metochat.feature.conversations.impl.ui.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * One row of the chat list, ready to render.
 *
 * @property nickname the peer's handle including the "@" prefix.
 */
@Immutable
@Serializable
internal data class ConversationItemUi(
    val id: String,
    val nickname: String,
    val fullName: String?,
    val avatarUrl: String?,
    val isOnline: Boolean,
)
