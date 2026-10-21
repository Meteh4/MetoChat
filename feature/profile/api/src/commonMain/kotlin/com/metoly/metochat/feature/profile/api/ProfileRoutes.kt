@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** The signed-in user's own profile: the "Profile" tab of Home. */
@Serializable
public data object ProfileRoute : NavKey

/** The files this device downloaded from its conversations, and the space they take (ADR 0014). */
@Serializable
public data object StorageRoute : NavKey

/** Every device the account is signed in on, and signing them out remotely (ADR 0038). */
@Serializable
public data object DevicesRoute : NavKey

public val profileNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ProfileRoute::class, ProfileRoute.serializer())
        subclass(StorageRoute::class, StorageRoute.serializer())
        subclass(DevicesRoute::class, DevicesRoute.serializer())
    }
}
