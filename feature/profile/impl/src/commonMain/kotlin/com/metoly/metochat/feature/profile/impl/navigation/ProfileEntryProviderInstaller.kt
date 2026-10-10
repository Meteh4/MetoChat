package com.metoly.metochat.feature.profile.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.profile.api.ProfileRoute
import com.metoly.metochat.feature.profile.impl.ui.ProfileDestination

internal class ProfileEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<ProfileRoute> {
            ProfileDestination()
        }
    }
}
