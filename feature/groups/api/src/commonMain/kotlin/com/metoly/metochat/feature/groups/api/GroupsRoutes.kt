@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Group chats: the "Groups" tab of Home. */
@Serializable
public data object GroupsRoute : NavKey

/**
 * A group's info and settings as a screen of its own (ADR 0029), opened from the group chat's
 * header: the photo and name, the members, the notifications, and the way out.
 */
@Serializable
public data class GroupInfoRoute(val conversationId: String) : NavKey

public val groupsNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(GroupsRoute::class, GroupsRoute.serializer())
        subclass(GroupInfoRoute::class, GroupInfoRoute.serializer())
    }
}
