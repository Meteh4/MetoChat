package com.metoly.metochat.feature.chat.api

import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Messages of one conversation. */
@Serializable
public data class ChatRoute(val conversationId: String) : NavKey

/** Full-screen photos and videos of one message, swipeable, starting at [startIndex]. */
@Serializable
public data class MediaViewerRoute(val items: List<MediaViewerItem>, val startIndex: Int = 0) : NavKey

@Serializable
public sealed interface MediaViewerItem {

    @Serializable
    public data class Image(val source: MediaSource) : MediaViewerItem

    /** [thumbnail] is shown until playback starts. */
    @Serializable
    public data class Video(val source: MediaSource, val thumbnail: MediaSource? = null) : MediaViewerItem
}

/** Choosing a place on a map (or the current location) and sending it to the conversation. */
@Serializable
public data class LocationPickerRoute(val conversationId: String) : NavKey

/** A shared location on a full-screen map. */
@Serializable
public data class LocationViewerRoute(val latitude: Double, val longitude: Double, val label: String? = null) : NavKey

public val chatNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ChatRoute::class, ChatRoute.serializer())
        subclass(MediaViewerRoute::class, MediaViewerRoute.serializer())
        subclass(LocationPickerRoute::class, LocationPickerRoute.serializer())
        subclass(LocationViewerRoute::class, LocationViewerRoute.serializer())
    }
}
