package com.metoly.metochat.feature.chat.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Messages of one conversation. */
@Serializable
public data class ChatRoute(val conversationId: String) : NavKey

/**
 * Full-screen photos and videos of a conversation, opened at file [position] of the message with
 * client id [clientId]; swiping walks through all the media of the conversation.
 */
@Serializable
public data class MediaViewerRoute(
    val conversationId: String,
    val clientId: String,
    val position: Int = 0,
) : NavKey

/** Choosing a place on a map (or the current location) and sending it to the conversation. */
@Serializable
public data class LocationPickerRoute(val conversationId: String) : NavKey

/** A shared location on a full-screen map. */
@Serializable
public data class LocationViewerRoute(val latitude: Double, val longitude: Double, val label: String? = null) : NavKey

/** The signed-in user's starred messages across all conversations. */
@Serializable
public data object StarredMessagesRoute : NavKey

public val chatNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ChatRoute::class, ChatRoute.serializer())
        subclass(MediaViewerRoute::class, MediaViewerRoute.serializer())
        subclass(LocationPickerRoute::class, LocationPickerRoute.serializer())
        subclass(LocationViewerRoute::class, LocationViewerRoute.serializer())
        subclass(StarredMessagesRoute::class, StarredMessagesRoute.serializer())
    }
}
