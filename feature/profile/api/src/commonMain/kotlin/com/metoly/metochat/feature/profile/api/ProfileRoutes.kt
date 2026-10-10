package com.metoly.metochat.feature.profile.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** The signed-in user's own profile: the "Profile" tab of Home. */
@Serializable
public data object ProfileRoute : NavKey

public val profileNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ProfileRoute::class, ProfileRoute.serializer())
    }
}
