@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.conversations.impl.navigation.ConversationsEntryProviderInstaller
import com.metoly.metochat.feature.conversations.impl.ui.ConversationsViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val conversationsFeatureModule: Module = module {
    // Explicit: the time zone keeps its default (the device's), which viewModelOf would not.
    viewModel {
        ConversationsViewModel(
            observeConversations = get(),
            observeOnlineUsers = get(),
            observeConnectivity = get(),
            loadMoreConversations = get(),
            searchConversations = get(),
            deleteConversation = get(),
            setConversationPinned = get(),
            setConversationArchived = get(),
            observeArchivedUnreadCount = get(),
            clock = get(),
        )
    }
    single<EntryProviderInstaller>(named("conversations")) { ConversationsEntryProviderInstaller() }
}
