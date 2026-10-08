package com.metoly.metochat.feature.chat.impl.di

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.chat.impl.navigation.ChatEntryProviderInstaller
import com.metoly.metochat.feature.chat.impl.ui.ChatUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

public val chatFeatureModule: Module = module {
    factoryOf(::ChatUseCases)
    // The id arrives as a String: Koin cannot look up parameters by value-class type.
    viewModel { (conversationId: String) ->
        ChatViewModel(
            conversationId = ConversationId(conversationId),
            useCases = get(),
            clock = get(),
        )
    }
    single<EntryProviderInstaller>(named("chat")) { ChatEntryProviderInstaller() }
}
