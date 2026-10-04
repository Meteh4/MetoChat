package com.metoly.metochat.feature.conversations.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.conversations.impl.navigation.ConversationsEntryProviderInstaller
import com.metoly.metochat.feature.conversations.impl.ui.ConversationsViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

public val conversationsFeatureModule: Module = module {
    viewModelOf(::ConversationsViewModel)
    single<EntryProviderInstaller>(named("conversations")) { ConversationsEntryProviderInstaller() }
}
