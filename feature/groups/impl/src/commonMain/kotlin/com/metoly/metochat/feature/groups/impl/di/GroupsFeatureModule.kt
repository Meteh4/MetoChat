package com.metoly.metochat.feature.groups.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.groups.impl.navigation.GroupsEntryProviderInstaller
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

public val groupsFeatureModule: Module = module {
    single<EntryProviderInstaller>(named("groups")) { GroupsEntryProviderInstaller() }
}
