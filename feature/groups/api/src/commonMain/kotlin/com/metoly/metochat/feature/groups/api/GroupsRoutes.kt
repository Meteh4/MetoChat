package com.metoly.metochat.feature.groups.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Group chats: the "Groups" tab of Home. */
@Serializable
public data object GroupsRoute : NavKey

public val groupsNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(GroupsRoute::class, GroupsRoute.serializer())
    }
}
