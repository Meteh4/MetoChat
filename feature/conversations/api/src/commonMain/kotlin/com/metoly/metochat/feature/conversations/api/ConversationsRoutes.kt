@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Chat list: the "Chats" tab of Home. */
@Serializable
public data object ConversationsRoute : NavKey

public val conversationsNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ConversationsRoute::class, ConversationsRoute.serializer())
    }
}
