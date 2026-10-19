@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Bottom sheet: find people by username, send friend requests and answer incoming ones. */
@Serializable
public data object AddFriendRoute : NavKey

/** Bottom sheet: pick a friend to start a direct chat with. */
@Serializable
public data object CreateChatRoute : NavKey

public val contactsNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(AddFriendRoute::class, AddFriendRoute.serializer())
        subclass(CreateChatRoute::class, CreateChatRoute.serializer())
    }
}
