package com.metoly.metochat.feature.chat.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Messages of one conversation. */
@Serializable
public data class ChatRoute(val conversationId: String) : NavKey

public val chatNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ChatRoute::class, ChatRoute.serializer())
    }
}
