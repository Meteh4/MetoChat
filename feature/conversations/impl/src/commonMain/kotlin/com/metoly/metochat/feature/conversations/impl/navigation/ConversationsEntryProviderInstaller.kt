@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.chat.api.ContactInfoRoute
import com.metoly.metochat.feature.contacts.api.AddFriendRoute
import com.metoly.metochat.feature.contacts.api.CreateChatRoute
import com.metoly.metochat.feature.conversations.api.ConversationsRoute
import com.metoly.metochat.feature.conversations.impl.ui.ConversationsDestination

internal class ConversationsEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<ConversationsRoute> {
            ConversationsDestination(
                onConversationClick = { conversationId -> navigator.navigate(ChatRoute(conversationId)) },
                onContactClick = { userId -> navigator.navigate(ContactInfoRoute(userId)) },
                onAddFriendClick = { navigator.navigate(AddFriendRoute) },
                onCreateChatClick = { navigator.navigate(CreateChatRoute) },
            )
        }
    }
}
