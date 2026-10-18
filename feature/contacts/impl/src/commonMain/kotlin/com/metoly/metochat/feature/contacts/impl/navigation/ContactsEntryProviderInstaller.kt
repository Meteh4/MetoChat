@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.core.navigation.SceneMetadata
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.contacts.api.AddFriendRoute
import com.metoly.metochat.feature.contacts.api.CreateChatRoute
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.AddFriendDestination
import com.metoly.metochat.feature.contacts.impl.ui.createchat.CreateChatDestination

/** Both destinations are modal bottom sheets; the app shell presents them (R-NAV-12). */
internal class ContactsEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<AddFriendRoute>(metadata = SceneMetadata.bottomSheet()) {
            AddFriendDestination()
        }
        entry<CreateChatRoute>(metadata = SceneMetadata.bottomSheet()) {
            // The chat takes the sheet's place, so back from it returns to the list.
            CreateChatDestination(
                onChatCreated = { conversationId -> navigator.replaceCurrent(ChatRoute(conversationId)) },
                onAddFriend = { navigator.navigate(AddFriendRoute) },
            )
        }
    }
}
