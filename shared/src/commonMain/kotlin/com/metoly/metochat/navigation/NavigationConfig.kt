package com.metoly.metochat.navigation

import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import com.metoly.metochat.app.RootState
import com.metoly.metochat.feature.auth.api.SignInRoute
import com.metoly.metochat.feature.auth.api.authNavKeySerializers
import com.metoly.metochat.feature.conversations.api.ConversationsRoute
import com.metoly.metochat.feature.conversations.api.conversationsNavKeySerializers
import kotlinx.serialization.modules.SerializersModule

/** Every feature's route serializers; required to save/restore back stacks on non-JVM platforms. */
internal val NavSavedStateConfiguration: SavedStateConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        include(authNavKeySerializers)
        include(conversationsNavKeySerializers)
    }
}

internal fun RootState.startDestination(): NavKey = when (this) {
    RootState.Auth -> SignInRoute
    RootState.Main -> ConversationsRoute
    RootState.Loading -> error("The loading state has no navigation graph")
}
