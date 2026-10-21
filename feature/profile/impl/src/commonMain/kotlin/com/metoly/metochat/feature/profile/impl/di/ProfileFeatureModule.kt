@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.profile.impl.navigation.ProfileEntryProviderInstaller
import com.metoly.metochat.feature.profile.impl.ui.ProfileViewModel
import com.metoly.metochat.feature.profile.impl.ui.devices.DevicesViewModel
import com.metoly.metochat.feature.profile.impl.ui.storage.StorageViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

val profileFeatureModule: Module = module {
    viewModelOf(::ProfileViewModel)
    // Spelled out: the view model's time zone is a default of its own, not something Koin resolves.
    viewModel {
        StorageViewModel(
            observeStoredMedia = get(),
            deleteStoredMedia = get(),
            deleteAllStoredMedia = get(),
            clock = get(),
        )
    }
    // Like StorageViewModel: the time zone is a default parameter, not a Koin definition.
    viewModel {
        DevicesViewModel(
            observeDeviceSessions = get(),
            refreshDeviceSessions = get(),
            revokeDeviceSession = get(),
            revokeOtherDeviceSessions = get(),
            clock = get(),
        )
    }
    single<EntryProviderInstaller>(named("profile")) { ProfileEntryProviderInstaller() }
}
