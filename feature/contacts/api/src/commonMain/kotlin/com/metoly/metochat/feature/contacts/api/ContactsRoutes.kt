@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Bottom sheet: find people by username and manage incoming friend requests. */
@Serializable
public data object AddFriendRoute : NavKey

/** Bottom sheet: pick a friend to start a direct chat with. */
@Serializable
public data object CreateChatRoute : NavKey

/** Bottom sheet: the signed-in user's invite QR code and `metochat://user/<handle>` link. */
@Serializable
public data object MyQrCodeRoute : NavKey

/**
 * Bottom sheet: the person behind a scanned or OS-opened invite link.
 *
 * @property handle the validated, normalized username, or an empty string for a malformed link.
 *   Routes carry primitives only (R-NAV-3); the screen resolves the profile by this handle.
 */
@Serializable
public data class UserInviteRoute(val handle: String) : NavKey

public val contactsNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(AddFriendRoute::class, AddFriendRoute.serializer())
        subclass(CreateChatRoute::class, CreateChatRoute.serializer())
        subclass(MyQrCodeRoute::class, MyQrCodeRoute.serializer())
        subclass(UserInviteRoute::class, UserInviteRoute.serializer())
    }
}
