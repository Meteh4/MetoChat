@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.navigation

import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import com.metoly.metochat.app.RootState
import com.metoly.metochat.feature.auth.api.SignInRoute
import com.metoly.metochat.feature.auth.api.authNavKeySerializers
import com.metoly.metochat.feature.chat.api.chatNavKeySerializers
import com.metoly.metochat.feature.contacts.api.contactsNavKeySerializers
import com.metoly.metochat.feature.conversations.api.conversationsNavKeySerializers
import com.metoly.metochat.feature.groups.api.groupsNavKeySerializers
import com.metoly.metochat.feature.home.api.HomeRoute
import com.metoly.metochat.feature.home.api.homeNavKeySerializers
import com.metoly.metochat.feature.profile.api.profileNavKeySerializers
import kotlinx.serialization.modules.SerializersModule

/** Every feature's route serializers; required to save/restore back stacks on non-JVM platforms. */
internal val NavSavedStateConfiguration: SavedStateConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        include(authNavKeySerializers)
        include(homeNavKeySerializers)
        include(conversationsNavKeySerializers)
        include(contactsNavKeySerializers)
        include(groupsNavKeySerializers)
        include(profileNavKeySerializers)
        include(chatNavKeySerializers)
    }
}

internal fun RootState.startDestination(): NavKey = when (this) {
    RootState.Auth -> SignInRoute
    RootState.Main -> HomeRoute
    RootState.Loading -> error("The loading state has no navigation graph")
}
