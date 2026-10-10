package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.serialization.Serializable

/**
 * The other participant, as shown in the top bar.
 *
 * @property title display name, or the handle when there is none.
 * @property handle e.g. "@jane".
 */
@Immutable
@Serializable
internal data class ChatPeerUi(
    val title: String,
    val handle: String,
    val avatarUrl: String?,
)

internal fun UserProfile.toChatPeerUi(): ChatPeerUi = ChatPeerUi(
    title = displayName?.takeIf { it.isNotBlank() } ?: "@$username",
    handle = "@$username",
    avatarUrl = avatarUrl,
)
