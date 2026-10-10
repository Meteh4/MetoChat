package com.metoly.metochat.feature.profile.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.profile.impl.navigation.ProfileEntryProviderInstaller
import com.metoly.metochat.feature.profile.impl.ui.ProfileViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

public val profileFeatureModule: Module = module {
    viewModelOf(::ProfileViewModel)
    single<EntryProviderInstaller>(named("profile")) { ProfileEntryProviderInstaller() }
}
