@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.profile.api.DevicesRoute
import com.metoly.metochat.feature.profile.api.LostInstallationDevicesRoute
import com.metoly.metochat.feature.profile.api.ProfileRoute
import com.metoly.metochat.feature.profile.api.StorageRoute
import com.metoly.metochat.feature.profile.impl.ui.ProfileDestination
import com.metoly.metochat.feature.profile.impl.ui.devices.DevicesDestination
import com.metoly.metochat.feature.profile.impl.ui.storage.StorageDestination

internal class ProfileEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<ProfileRoute> {
            ProfileDestination(
                onOpenStorage = { navigator.navigate(StorageRoute) },
                onOpenDevices = { navigator.navigate(DevicesRoute) },
            )
        }
        entry<StorageRoute> {
            StorageDestination(onBack = { navigator.goBack() })
        }
        entry<DevicesRoute> {
            DevicesDestination(onBack = { navigator.goBack() })
        }
        entry<LostInstallationDevicesRoute> {
            DevicesDestination(onBack = { navigator.goBack() }, lostInstallationMode = true)
        }
    }
}
