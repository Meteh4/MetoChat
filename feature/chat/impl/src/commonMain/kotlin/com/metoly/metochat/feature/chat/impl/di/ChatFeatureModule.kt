@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.chat.impl.navigation.ChatEntryProviderInstaller
import com.metoly.metochat.feature.chat.impl.ui.ChatComposerDraftUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatMediaUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatOpenIntents
import com.metoly.metochat.feature.chat.impl.ui.ChatStickerHandoff
import com.metoly.metochat.feature.chat.impl.ui.sticker.picker.StickerPickerViewModel
import com.metoly.metochat.feature.chat.impl.ui.ChatOpeningCache
import com.metoly.metochat.feature.chat.impl.ui.ChatPeerUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatStickerUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatUseCases
import com.metoly.metochat.feature.chat.impl.ui.ChatViewModel
import com.metoly.metochat.feature.chat.impl.ui.contact.ContactInfoUseCases
import com.metoly.metochat.feature.chat.impl.ui.contact.ContactInfoViewModel
import com.metoly.metochat.feature.chat.impl.ui.forward.ForwardViewModel
import com.metoly.metochat.feature.chat.impl.ui.location.LocationPickerViewModel
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.media.MediaViewerUseCases
import com.metoly.metochat.feature.chat.impl.ui.media.MediaViewerViewModel
import com.metoly.metochat.feature.chat.impl.ui.media.gallery.ConversationMediaViewModel
import com.metoly.metochat.feature.chat.impl.ui.ChatSearchViewModel
import com.metoly.metochat.feature.chat.impl.ui.starred.StarredMessagesViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val chatFeatureModule: Module = module {
    factoryOf(::ChatMediaUseCases)
    // Where a file is for this device outlives the screen showing it: leaving a chat does not
    // forget what its downloads achieved, and coming back does not ask for them again.
    single { MediaDownloads() }
    single {
        val session = get<SessionRepository>()
        ChatOpeningCache(
            currentUserId = { (session.authState.value as? AuthState.SignedIn)?.user?.id },
        )
    }
    factoryOf(::ChatStickerUseCases)
    // The chat gathers more dependencies than Koin's `factoryOf` overloads reach, so the call
    // is spelled out: every parameter is still resolved from the module graph by its type.
    factory {
        ChatUseCases(
            observeConversation = get(),
            observeMessages = get(),
            observeTypingUsers = get(),
            observeOnlineUsers = get(),
            observeUserPresence = get(),
            loadOlderMessages = get(),
            sendMessage = get(),
            retryMessage = get(),
            discardMessage = get(),
            decryptMessage = get(),
            deviceTrust = get(),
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
            setConversationArchived = get(),
            setActiveConversation = get(),
            media = get(),
            stickers = get(),
            peer = get(),
            composerDraft = get(),
            unfurlLink = get(),
            observeRecentReactions = get(),
            security = get(),
            verifySafetyNumber = get(),
            sealed = get(),
            getMlsDeviceComparisons = get(),
            markMlsDeviceCompared = get(),
        )
    }
    factoryOf(::ChatPeerUseCases)
    factoryOf(::ChatComposerDraftUseCases)
    factoryOf(::MediaViewerUseCases)
    // Ids arrive as Strings: Koin cannot look up parameters by value-class type.
    viewModel { (conversationId: String) ->
        ChatViewModel(
            conversationId = ConversationId(conversationId),
            useCases = get(),
            clock = get(),
            downloads = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            openingCache = get(),
            chatIntents = get(),
            stickerHandoff = get(),
            qrCodeScanner = get(),
        )
    }
    viewModel { (conversationId: String, initialPackId: String) ->
        StickerPickerViewModel(
            conversationId = ConversationId(conversationId),
            initialPackId = initialPackId.takeIf(String::isNotEmpty),
            useCases = get(),
            handoff = get(),
        )
    }
    viewModel { (conversationId: String) ->
        ChatSearchViewModel(
            conversationId = ConversationId(conversationId), observeMessages = get(),
            observeConversation = get(), searchMessages = get(), decryptMessage = get(),
            security = get(), openingCache = get(), clock = get(),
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
    viewModel {
        StarredMessagesViewModel(
            loadStarredMessages = get(),
            setMessageStar = get(),
            observeConversations = get(),
            observeCurrentUser = get(),
            chatIntents = get(),
            clock = get(),
        )
    }
    // What another screen asks of a chat (the contact info's "search in chat"): one for the app.
    single { ChatOpenIntents() }
    single { ChatStickerHandoff() }
    single { com.metoly.metochat.feature.chat.impl.ui.ExternalChatShare(get()) }
    factory {
        ContactInfoUseCases(
            getUserProfile = get(),
            observeConversation = get(),
            observeConversations = get(),
            observeOnlineUsers = get(),
            observeUserPresence = get(),
            observePresenceVisibility = get(),
            observeRelationship = get(),
            sendFriendRequest = get(),
            respondToFriendRequest = get(),
            removeFriend = get(),
            blockUser = get(),
            reportUser = get(),
            observeConversationMedia = get(),
            observeGroups = get(),
            setConversationMuted = get(),
            deleteConversation = get(),
            createDirectConversation = get(),
        )
    }
    viewModel { (userId: String, conversationId: String?) ->
        ContactInfoViewModel(
            userId = UserId(userId),
            initialConversationId = conversationId?.let(::ConversationId),
            useCases = get(),
            clock = get(),
        )
    }
    viewModel { (conversationId: String) ->
        ConversationMediaViewModel(
            conversationId = ConversationId(conversationId),
            observeConversationMedia = get(),
            loadOlderMessages = get(),
        )
    }
    // The forward picker reads the chat list and copies one message into the chat it is given
    // (ADR 0005 §8). The message id arrives as a String: Koin cannot look up value-class parameters.
    viewModel { (sourceMessageId: String) ->
        ForwardViewModel(
            sourceMessageId = sourceMessageId,
            observeConversations = get(),
            loadMoreConversations = get(),
            searchConversations = get(),
            observeConnectivity = get(),
            forwardMessage = get(),
        )
    }
    single<EntryProviderInstaller>(named("chat")) {
        ChatEntryProviderInstaller(chatOpenIntents = get(), pendingJump = get(), clock = get())
    }
}
