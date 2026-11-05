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

/** The same device list, with an explicit lost-installation warning and no bulk sign-out action.
 * A chat may suggest this route, but neither the route nor navigation revokes a session. */
@Serializable
public data object LostInstallationDevicesRoute : NavKey

public val profileNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ProfileRoute::class, ProfileRoute.serializer())
        subclass(StorageRoute::class, StorageRoute.serializer())
        subclass(DevicesRoute::class, DevicesRoute.serializer())
        subclass(LostInstallationDevicesRoute::class, LostInstallationDevicesRoute.serializer())
    }
}
