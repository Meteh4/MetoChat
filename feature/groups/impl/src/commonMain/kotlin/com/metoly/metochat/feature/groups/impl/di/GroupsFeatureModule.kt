package com.metoly.metochat.feature.groups.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.groups.impl.navigation.GroupsEntryProviderInstaller
import com.metoly.metochat.feature.groups.impl.ui.GroupsViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

public val groupsFeatureModule: Module = module {
    viewModelOf(::GroupsViewModel)
    single<EntryProviderInstaller>(named("groups")) { GroupsEntryProviderInstaller() }
}
