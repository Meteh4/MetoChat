package com.metoly.metochat.feature.chat.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.chat.impl.navigation.ChatEntryProviderInstaller
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

public val chatFeatureModule: Module = module {
    single<EntryProviderInstaller>(named("chat")) { ChatEntryProviderInstaller() }
}
