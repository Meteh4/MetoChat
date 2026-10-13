package com.metoly.metochat.feature.chat.impl.di

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.chat.impl.navigation.ChatEntryProviderInstaller
import com.metoly.metochat.feature.chat.impl.ui.ChatMediaUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatStickerUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatViewModel
import com.metoly.metochat.feature.chat.impl.ui.location.LocationPickerViewModel
import com.metoly.metochat.feature.chat.impl.ui.media.MediaViewerUseCases
import com.metoly.metochat.feature.chat.impl.ui.media.MediaViewerViewModel
import com.metoly.metochat.feature.chat.impl.ui.starred.StarredMessagesViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

public val chatFeatureModule: Module = module {
    factoryOf(::ChatMediaUseCases)
    factoryOf(::ChatStickerUseCases)
    // The chat gathers 23 use cases, one more than Koin's `factoryOf` overloads reach, so the call
    // is spelled out: every parameter is still resolved from the module graph by its type.
    factory {
        ChatUseCases(
            observeConversation = get(),
            observeMessages = get(),
            observeTypingUsers = get(),
            observeOnlineUsers = get(),
            loadOlderMessages = get(),
            searchMessages = get(),
            sendMessage = get(),
            retryMessage = get(),
            discardMessage = get(),
            setTyping = get(),
            markConversationRead = get(),
            observeConnectivity = get(),
            editMessage = get(),
            deleteMessageForEveryone = get(),
            deleteMessagesForMe = get(),
            setMessageReaction = get(),
            setMessageStar = get(),
            voteOnPoll = get(),
            deleteConversation = get(),
            setConversationMuted = get(),
            setActiveConversation = get(),
            media = get(),
            stickers = get(),
        )
    }
    factoryOf(::MediaViewerUseCases)
    // Ids arrive as Strings: Koin cannot look up parameters by value-class type.
    viewModel { (conversationId: String) ->
        ChatViewModel(
            conversationId = ConversationId(conversationId),
            useCases = get(),
            clock = get(),
        )
    }
    viewModel { (conversationId: String, clientId: String, position: Int) ->
        MediaViewerViewModel(
            conversationId = ConversationId(conversationId),
            startClientId = clientId,
            startPosition = position,
            useCases = get(),
            clock = get(),
        )
    }
    viewModel { (conversationId: String) ->
        LocationPickerViewModel(
            conversationId = ConversationId(conversationId),
            describeLocation = get(),
            searchPlaces = get(),
            getCurrentLocation = get(),
            sendMessage = get(),
        )
    }
    viewModel { StarredMessagesViewModel(loadStarredMessages = get()) }
    single<EntryProviderInstaller>(named("chat")) { ChatEntryProviderInstaller() }
}
