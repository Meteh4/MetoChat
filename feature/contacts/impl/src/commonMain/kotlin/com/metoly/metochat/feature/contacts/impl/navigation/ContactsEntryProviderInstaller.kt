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
import com.metoly.metochat.feature.contacts.api.MyQrCodeRoute
import com.metoly.metochat.feature.contacts.api.UserInviteRoute
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.AddFriendDestination
import com.metoly.metochat.feature.contacts.impl.ui.createchat.CreateChatDestination
import com.metoly.metochat.feature.contacts.impl.ui.myqrcode.MyQrCodeDestination
import com.metoly.metochat.feature.contacts.impl.ui.userinvite.UserInviteDestination

/** Contact destinations are modal bottom sheets; the app shell presents them (R-NAV-15). */
internal class ContactsEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<AddFriendRoute>(metadata = SceneMetadata.bottomSheet()) {
            AddFriendDestination(
                onMyQrCodeClick = { navigator.navigate(MyQrCodeRoute) },
                onOpenInvite = { handle -> navigator.navigate(UserInviteRoute(handle)) },
            )
        }
        entry<CreateChatRoute>(metadata = SceneMetadata.bottomSheet()) {
            // The chat takes the sheet's place, so back from it returns to the list.
            CreateChatDestination(
                onChatCreated = { conversationId -> navigator.replaceCurrent(ChatRoute(conversationId)) },
                onAddFriend = { navigator.navigate(AddFriendRoute) },
            )
        }
        entry<MyQrCodeRoute>(metadata = SceneMetadata.bottomSheet()) {
            MyQrCodeDestination()
        }
        entry<UserInviteRoute>(metadata = SceneMetadata.bottomSheet()) { route ->
            UserInviteDestination(
                handle = route.handle,
                // A self-invite is not an error; turn the sheet into the useful version of it.
                onOpenMyQrCode = { navigator.replaceCurrent(MyQrCodeRoute) },
                // Scans come from Add friend; external links do not. Reuse it when it exists,
                // otherwise replace the dead-end invite sheet with it.
                onOpenAddFriend = {
                    if (!navigator.popUpTo(AddFriendRoute)) navigator.replaceCurrent(AddFriendRoute)
                },
            )
        }
    }
}
