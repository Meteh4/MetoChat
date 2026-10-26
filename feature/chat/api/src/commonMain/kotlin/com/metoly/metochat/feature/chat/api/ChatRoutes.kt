@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/**
 * Messages of one conversation.
 *
 * @property targetMessageId set by a home-screen widget deep link (ADR 0049 §5): the chat opens
 *   scrolled to and highlighting this message. `null` for an ordinary open. It is an id only
 *   (R-NAV-3); the chat screen loads the message from its repository.
 */
@Serializable
public data class ChatRoute(val conversationId: String, val targetMessageId: String? = null) : NavKey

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

/**
 * The contact info of user [userId] (ADR 0029): who they are, where the signed-in user stands
 * with them, and what the two share. [conversationId] is the direct chat it was opened from, when
 * it was opened from one; otherwise the screen looks the chat up itself.
 */
@Serializable
public data class ContactInfoRoute(val userId: String, val conversationId: String? = null) : NavKey

/** All the photos and videos of a conversation, as a gallery; a tap opens the media viewer. */
@Serializable
public data class ConversationMediaRoute(val conversationId: String) : NavKey

/**
 * The picker that forwards the stored message [sourceMessageId] into a chat of the user's choice
 * (ADR 0005 §8). It forwards and reports on its own, so nothing travels back to the chat screen.
 */
@Serializable
public data class ForwardMessageRoute(val sourceMessageId: String) : NavKey

public val chatNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ChatRoute::class, ChatRoute.serializer())
        subclass(MediaViewerRoute::class, MediaViewerRoute.serializer())
        subclass(LocationPickerRoute::class, LocationPickerRoute.serializer())
        subclass(LocationViewerRoute::class, LocationViewerRoute.serializer())
        subclass(StarredMessagesRoute::class, StarredMessagesRoute.serializer())
        subclass(ContactInfoRoute::class, ContactInfoRoute.serializer())
        subclass(ConversationMediaRoute::class, ConversationMediaRoute.serializer())
        subclass(ForwardMessageRoute::class, ForwardMessageRoute.serializer())
    }
}
