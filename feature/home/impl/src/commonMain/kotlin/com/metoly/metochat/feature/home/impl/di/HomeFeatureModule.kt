@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.home.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.home.impl.navigation.HomeEntryProviderInstaller
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

val homeFeatureModule: Module = module {
    single<EntryProviderInstaller>(named("home")) { HomeEntryProviderInstaller() }
}
