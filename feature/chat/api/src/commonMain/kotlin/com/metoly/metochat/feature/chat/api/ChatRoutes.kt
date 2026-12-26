@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.api

import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.HeroDestination
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/**
 * Messages of one conversation. Carries only the conversation id (R-NAV-3): "open at a specific
 * message" requests never live in a route, because routes are persisted in the saved back stack — a
 * restored app would otherwise replay a stale widget jump. They travel through the ephemeral
 * `PendingMessageJump` port instead (ADR 0049 §5).
 */
@Serializable
public data class ChatRoute(val conversationId: String) : NavKey

/**
 * Full-screen photos and videos of a conversation, opened at file [position] of the message with
 * client id [clientId]; swiping walks through all the media of the conversation.
 *
 * A [HeroDestination]: the bubble the user tapped hands its photo to this screen (R-MOT-13), so the
 * step is a crossfade instead of the graph's slide — the photo is the only thing that travels.
 */
@Serializable
public data class MediaViewerRoute(
    val conversationId: String,
    val clientId: String,
    val position: Int = 0,
) : HeroDestination

/** Choosing a place on a map (or the current location) and sending it to the conversation. */
@Serializable
public data class LocationPickerRoute(val conversationId: String) : NavKey

/** A shared location on a full-screen map. */
@Serializable
public data class LocationViewerRoute(val latitude: Double, val longitude: Double, val label: String? = null) : NavKey

/** Search within a conversation; query and results never enter the saved back stack. */
@Serializable
public data class ChatSearchRoute(val conversationId: String) : NavKey

/** The sticker-library bottom sheet belonging to one conversation. */
@Serializable
public data class StickerPickerRoute(
    val conversationId: String,
    val initialPackId: String? = null,
    val stickerSaved: Boolean = false,
) : NavKey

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
        subclass(ChatSearchRoute::class, ChatSearchRoute.serializer())
        subclass(StickerPickerRoute::class, StickerPickerRoute.serializer())
        subclass(MediaViewerRoute::class, MediaViewerRoute.serializer())
        subclass(LocationPickerRoute::class, LocationPickerRoute.serializer())
        subclass(LocationViewerRoute::class, LocationViewerRoute.serializer())
        subclass(StarredMessagesRoute::class, StarredMessagesRoute.serializer())
        subclass(ContactInfoRoute::class, ContactInfoRoute.serializer())
        subclass(ConversationMediaRoute::class, ConversationMediaRoute.serializer())
        subclass(ForwardMessageRoute::class, ForwardMessageRoute.serializer())
    }
}
